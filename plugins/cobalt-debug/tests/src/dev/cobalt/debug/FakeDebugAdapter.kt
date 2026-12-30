package dev.cobalt.debug

import org.eclipse.lsp4j.debug.Capabilities
import org.eclipse.lsp4j.debug.ConfigurationDoneArguments
import org.eclipse.lsp4j.debug.ContinueArguments
import org.eclipse.lsp4j.debug.ContinueResponse
import org.eclipse.lsp4j.debug.DisconnectArguments
import org.eclipse.lsp4j.debug.EvaluateArguments
import org.eclipse.lsp4j.debug.EvaluateResponse
import org.eclipse.lsp4j.debug.InitializeRequestArguments
import org.eclipse.lsp4j.debug.NextArguments
import org.eclipse.lsp4j.debug.SetBreakpointsArguments
import org.eclipse.lsp4j.debug.SetBreakpointsResponse
import org.eclipse.lsp4j.debug.SetVariableArguments
import org.eclipse.lsp4j.debug.SetVariableResponse
import org.eclipse.lsp4j.debug.Source
import org.eclipse.lsp4j.debug.StackFrame
import org.eclipse.lsp4j.debug.StackTraceArguments
import org.eclipse.lsp4j.debug.StackTraceResponse
import org.eclipse.lsp4j.debug.StartDebuggingRequestArguments
import org.eclipse.lsp4j.debug.StartDebuggingRequestArgumentsType
import org.eclipse.lsp4j.debug.StoppedEventArguments
import org.eclipse.lsp4j.debug.ThreadsResponse
import org.eclipse.lsp4j.debug.launch.DSPLauncher
import org.eclipse.lsp4j.debug.services.IDebugProtocolClient
import org.eclipse.lsp4j.debug.services.IDebugProtocolServer
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.eclipse.lsp4j.debug.Breakpoint as DapBreakpoint
import org.eclipse.lsp4j.debug.Thread as DapThread

internal const val REQUEST_TIMEOUT_SECONDS = 20L

/** A debug adapter in the test process. Each session stops one time, on [stopLine] of [stopFile]. */
internal class FakeDebugAdapter(private val stopFile: String = "", private val stopLine: Int = 1) : IDebugProtocolServer, AutoCloseable {
  private val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
  val requests = LinkedBlockingQueue<Pair<String, Any?>>()
  private val connected = CompletableFuture<Socket>()

  @Volatile
  private lateinit var client: IDebugProtocolClient

  val endpoint: DapEndpoint = DapEndpoint.TokenLoopback(server.localPort, "secret")
  val receivedToken = CompletableFuture<String>()
  var launchError: String? = null

  init {
    thread(isDaemon = true, name = "FakeDebugAdapter") {
      try {
        while (true) serve(server.accept())
      }
      catch (_: SocketException) {
      }
    }
  }

  private fun serve(socket: Socket) {
    val input = socket.getInputStream()
    receivedToken.complete(generateSequence { input.read().takeIf { it != '\n'.code } }.map { it.toChar() }.joinToString(""))
    val launcher = DSPLauncher.createServerLauncher(this, input, socket.getOutputStream())
    client = launcher.remoteProxy
    launcher.startListening()
    connected.complete(socket)
  }

  fun startChildSession(name: String) {
    client.startDebugging(StartDebuggingRequestArguments().apply {
      request = StartDebuggingRequestArgumentsType.LAUNCH
      configuration = mapOf("name" to name)
    })
  }

  /** Waits for the next request with this [name] and returns its arguments. */
  inline fun <reified T> request(name: String): T {
    while (true) {
      val (method, arguments) = requests.poll(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS) ?: error("No request '$name'")
      if (method == name) return arguments as T
    }
  }

  fun disconnectClient() = connected.get(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS).close()

  override fun close() {
    server.close()
    connected.getNow(null)?.close()
  }

  private fun <T> record(name: String, arguments: Any?, answer: T?): CompletableFuture<T> {
    requests.add(name to arguments)
    return CompletableFuture<T>().apply { complete(answer) }
  }

  override fun initialize(args: InitializeRequestArguments): CompletableFuture<Capabilities> = record("initialize", args, Capabilities().apply {
    supportsConfigurationDoneRequest = true
    supportsConditionalBreakpoints = true
    supportsLogPoints = true
    supportsSetVariable = true
  })

  override fun launch(args: Map<String, Any>): CompletableFuture<Void> {
    launchError?.let { return CompletableFuture.failedFuture(IllegalStateException(it)) }
    client.initialized()
    return record("launch", args, null)
  }

  override fun attach(args: Map<String, Any>): CompletableFuture<Void> {
    client.initialized()
    return record("attach", args, null)
  }

  override fun setBreakpoints(args: SetBreakpointsArguments): CompletableFuture<SetBreakpointsResponse> =
    record("setBreakpoints", args, SetBreakpointsResponse().apply {
      breakpoints = Array(args.breakpoints.size) { index -> DapBreakpoint().apply { id = index; isVerified = true } }
    })

  override fun configurationDone(args: ConfigurationDoneArguments): CompletableFuture<Void> {
    client.stopped(StoppedEventArguments().apply { reason = "breakpoint"; threadId = 7 })
    return record("configurationDone", args, null)
  }

  override fun threads(): CompletableFuture<ThreadsResponse> = record("threads", null, ThreadsResponse().apply {
    threads = arrayOf(DapThread().apply { id = 7; name = "main" })
  })

  override fun stackTrace(args: StackTraceArguments): CompletableFuture<StackTraceResponse> = record("stackTrace", args, StackTraceResponse().apply {
    stackFrames = arrayOf(StackFrame().apply {
      id = 70
      name = "total"
      line = stopLine
      source = Source().apply { path = stopFile }
    })
  })

  override fun next(args: NextArguments): CompletableFuture<Void> = record("next", args, null)

  override fun continue_(args: ContinueArguments): CompletableFuture<ContinueResponse> = record("continue", args, ContinueResponse())

  override fun evaluate(args: EvaluateArguments): CompletableFuture<EvaluateResponse> = record("evaluate", args, EvaluateResponse().apply {
    result = "3"
    type = "int"
  })

  override fun setVariable(args: SetVariableArguments): CompletableFuture<SetVariableResponse> = record("setVariable", args, SetVariableResponse())

  override fun disconnect(args: DisconnectArguments): CompletableFuture<Void> = record("disconnect", args, null)
}
