package dev.cobalt.vscode.exthost

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.diagnostic.rethrowControlFlowException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.IOException
import java.nio.channels.Channels
import java.nio.channels.SocketChannel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

private val LOG = logger<ExtensionHostConnection>()
private const val INITIALIZED: Byte = 1
private const val READY: Byte = 2

/** VS Code recognizes some errors by their [name]. */
internal class ExtensionHostException(message: String, val name: String = "Error") : Exception(message)

/** Sends a call to the extension host and does not wait for the answer. Calls arrive in the order in which they are sent. */
internal fun interface HostNotifier {
  fun notify(proxy: String, method: String, vararg arguments: JsonElement)
}

/** Answers the calls of the extension host. The calls start in the order in which they arrive. */
internal fun interface HostCallHandler {
  suspend fun handle(proxy: String, method: String, arguments: List<RpcValue>): RpcValue
}

internal class ExtensionHostConnection(
  private val channel: SocketChannel,
  private val proxyIds: ProxyIds,
  private val handler: HostCallHandler,
) : HostNotifier {
  private val outgoing = Channel<ProtocolFrame>(Channel.UNLIMITED)
  private val lastOutgoingId = AtomicInteger()
  private val lastRequestId = AtomicInteger()
  private val pendingCalls = ConcurrentHashMap<Int, CompletableDeferred<RpcValue>>()
  private val runningHandlers = ConcurrentHashMap<Int, Job>()

  @Volatile
  private var isClosed = false

  /** Runs until the extension host closes the connection. Calls [onInitialized] when the host accepts calls and before the first call of the host. */
  suspend fun run(initData: JsonElement, onInitialized: suspend () -> Unit) {
    try {
      coroutineScope {
        val writer = launch { writeFrames() }
        val input = DataInputStream(BufferedInputStream(Channels.newInputStream(channel)))
        expectHandshake(input, READY)
        sendData(initData.toString().toByteArray())
        expectHandshake(input, INITIALIZED)
        val starter = launch(start = CoroutineStart.UNDISPATCHED) { onInitialized() }
        while (true) {
          val data = readData(input) ?: break
          receive(this, RpcMessage.decode(data))
        }
        close()
        starter.cancel()
        writer.cancel()
        runningHandlers.values.forEach(Job::cancel)
      }
    }
    finally {
      close()
    }
  }

  /** The extension host deactivates the extensions and exits when the connection closes. */
  private fun close() {
    isClosed = true
    outgoing.close()
    channel.close()
    val error = ExtensionHostException("The extension host stopped")
    pendingCalls.values.forEach { it.completeExceptionally(error) }
  }

  override fun notify(proxy: String, method: String, vararg arguments: JsonElement) = notifyValues(proxy, method, arguments.map(RpcValue::Json))

  fun notifyValues(proxy: String, method: String, arguments: List<RpcValue>) {
    sendMessage(RpcMessage.Request(lastRequestId.incrementAndGet(), proxyIds.id(proxy), method, arguments))
  }

  /** The extension host gives a method with a cancellation token such a token only if [isCancellable] is set. */
  suspend fun call(proxy: String, method: String, vararg arguments: JsonElement, isCancellable: Boolean = false): RpcValue {
    val requestId = lastRequestId.incrementAndGet()
    val answer = CompletableDeferred<RpcValue>()
    pendingCalls[requestId] = answer
    try {
      if (isClosed) throw ExtensionHostException("The extension host stopped")
      sendMessage(RpcMessage.Request(requestId, proxyIds.id(proxy), method, arguments.map(RpcValue::Json), isCancellable))
      return answer.await()
    }
    catch (e: CancellationException) {
      if (isCancellable) sendMessage(RpcMessage.Cancel(requestId))
      throw e
    }
    finally {
      pendingCalls.remove(requestId)
    }
  }

  private fun sendMessage(message: RpcMessage) = sendData(message.encode())

  /** The lock keeps the frame numbers in the order of the queue. */
  private fun sendData(data: ByteArray) {
    synchronized(lastOutgoingId) {
      outgoing.trySend(ProtocolFrame(ProtocolFrame.REGULAR, lastOutgoingId.incrementAndGet(), acknowledgedId = 0, data))
    }
  }

  private suspend fun writeFrames() {
    for (frame in outgoing) {
      runInterruptible(Dispatchers.IO) {
        val bytes = frame.encode()
        while (bytes.hasRemaining()) channel.write(bytes)
      }
    }
  }

  /** Returns `null` at the end of the connection. */
  private suspend fun readData(input: DataInputStream): ByteArray? {
    while (true) {
      val frame = runInterruptible(Dispatchers.IO) { ProtocolFrame.read(input) } ?: return null
      if (frame.type != ProtocolFrame.REGULAR) continue
      outgoing.trySend(ProtocolFrame(ProtocolFrame.ACKNOWLEDGE, id = 0, acknowledgedId = frame.id, data = ByteArray(0)))
      return frame.data
    }
  }

  private suspend fun expectHandshake(input: DataInputStream, expected: Byte) {
    val data = readData(input) ?: throw IOException("The extension host stopped during the start")
    if (!data.contentEquals(byteArrayOf(expected))) throw IOException("The extension host did not answer with the start message $expected")
  }

  private fun receive(scope: CoroutineScope, message: RpcMessage) {
    when (message) {
      is RpcMessage.Request -> {
        sendMessage(RpcMessage.Acknowledged(message.requestId))
        // The handler runs here until it waits for the first time, so the handlers start in the order of the calls.
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) { sendMessage(answer(message)) }
        runningHandlers[message.requestId] = job
        job.invokeOnCompletion { runningHandlers.remove(message.requestId) }
      }
      is RpcMessage.Reply -> pendingCalls.remove(message.requestId)?.complete(message.value)
      is RpcMessage.Failure -> {
        val error = message.error?.toString() ?: "unknown error"
        val waiting = pendingCalls.remove(message.requestId)
        if (waiting == null) LOG.warn("A call to the extension host failed: $error")
        else waiting.completeExceptionally(ExtensionHostException(errorText(message.error) ?: error))
      }
      is RpcMessage.Cancel -> runningHandlers[message.requestId]?.cancel()
      is RpcMessage.Acknowledged -> Unit
    }
  }

  private suspend fun answer(request: RpcMessage.Request): RpcMessage = try {
    val proxy = proxyIds.name(request.proxyId) ?: throw ExtensionHostException("Unknown call group ${request.proxyId}")
    RpcMessage.Reply(request.requestId, handler.handle(proxy, request.method, request.arguments))
  }
  catch (e: CancellationException) {
    sendMessage(RpcMessage.Failure(request.requestId, errorJson("Canceled", "Canceled")))
    throw e
  }
  catch (e: Exception) {
    rethrowControlFlowException(e)
    if (e !is ExtensionHostException) LOG.warn("The call ${request.method} of the extension host failed", e)
    RpcMessage.Failure(request.requestId, errorJson((e as? ExtensionHostException)?.name ?: "Error", e.message ?: e.javaClass.simpleName))
  }

  private fun errorText(error: JsonElement?): String? =
    ((error as? JsonObject)?.get("message"))?.takeIf(JsonElement::isJsonPrimitive)?.asString

  private fun errorJson(name: String, message: String) = JsonObject().apply {
    addProperty("\$isError", true)
    addProperty("name", name)
    addProperty("message", message)
    addProperty("stack", "")
  }
}
