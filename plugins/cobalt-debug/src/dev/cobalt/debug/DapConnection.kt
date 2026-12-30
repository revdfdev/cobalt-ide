package dev.cobalt.debug

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.Key
import com.intellij.util.concurrency.AppExecutorUtil
import org.eclipse.lsp4j.debug.launch.DSPLauncher
import org.eclipse.lsp4j.debug.services.IDebugProtocolClient
import org.eclipse.lsp4j.debug.services.IDebugProtocolServer
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.SocketChannel
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean

private val LOG = logger<DapConnection>()

private const val CONNECT_TIMEOUT_MS = 30_000L
private const val CONNECT_RETRY_MS = 100L
private const val EXIT_WAIT_SECONDS = 2L
private const val PROXY_PORT_PREFIX = "COBALT_DAP_PORT="
private const val MAX_PROXY_LINE = 256

/** Prints text of the adapter or the program to the console of the session. */
internal typealias DapOutput = (text: String, type: Key<*>) -> Unit

/** One DAP connection to a debug adapter, and the adapter process if Cobalt started it. */
internal class DapConnection private constructor(
  val server: IDebugProtocolServer,
  /** Where a child session of js-debug connects, or null if the adapter takes no second connection. */
  val endpoint: DapEndpoint?,
  private val adapterProcess: Process?,
  private val channel: Closeable?,
  private val listening: Future<Void>,
  private val socketFolder: Path?,
) {
  private val closed = AtomicBoolean()

  /** Runs [action] on a pooled thread when the adapter closes the connection. */
  fun whenClosed(action: () -> Unit) {
    AppExecutorUtil.getAppExecutorService().execute {
      try {
        listening.get()
      }
      catch (e: java.util.concurrent.ExecutionException) {
        LOG.debug(e)
      }
      catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
      }
      action()
    }
  }

  /** Closes the connection and stops the adapter process. It can block for some seconds, so call it off the EDT. */
  fun close() {
    if (!closed.compareAndSet(false, true)) {
      return
    }
    try {
      channel?.close()
    }
    catch (e: IOException) {
      LOG.debug(e)
    }
    val process = adapterProcess ?: return
    try {
      stopProcess(process)
    }
    finally {
      socketFolder?.let { deleteSocketFolder(it) }
    }
  }

  private fun stopProcess(process: Process) {
    try {
      process.outputStream.close()
    }
    catch (e: IOException) {
      LOG.debug(e)
    }
    try {
      if (!process.waitFor(EXIT_WAIT_SECONDS, TimeUnit.SECONDS)) {
        process.destroy()
        if (!process.waitFor(EXIT_WAIT_SECONDS, TimeUnit.SECONDS)) {
          process.destroyForcibly()
        }
      }
    }
    catch (e: InterruptedException) {
      process.destroyForcibly()
      Thread.currentThread().interrupt()
    }
  }

  companion object {
    /** Starts the adapter of [spec] if needed and connects [client] to it. It blocks, so call it off the EDT. */
    fun start(spec: DapLaunchSpec, client: IDebugProtocolClient, output: DapOutput): DapConnection {
      return when (val transport = spec.transport) {
        DapTransport.Stdio -> {
          val process = startAdapter(spec.adapterCommand, spec)
          pump(process.errorStream, ProcessOutputTypes.STDERR, output)
          connect(client, process.inputStream, process.outputStream, process, null, null, null)
        }
        DapTransport.Dial -> {
          ServerSocket(0, 1, InetAddress.getByName(DapLaunchSpecs.LOOPBACK)).use { server ->
            val address = "${DapLaunchSpecs.LOOPBACK}:${server.localPort}"
            val process = startAdapter(spec.adapterCommand + "--client-addr=$address", spec)
            pump(process.inputStream, ProcessOutputTypes.STDOUT, output)
            pump(process.errorStream, ProcessOutputTypes.STDERR, output)
            val socket = destroyOnFailure(process) { accept(server, process) }
            connect(client, socket.getInputStream(), socket.getOutputStream(), process, socket, null, null)
          }
        }
        is DapTransport.Listen -> {
          val process = startAdapter(spec.adapterCommand, spec)
          pump(process.inputStream, ProcessOutputTypes.STDOUT, output)
          pump(process.errorStream, ProcessOutputTypes.STDERR, output)
          val folder = (transport.endpoint as? DapEndpoint.UnixSocket)?.path?.parent
          val stream = try {
            destroyOnFailure(process) { open(transport.endpoint, process) }
          }
          catch (e: ExecutionException) {
            folder?.let { deleteSocketFolder(it) }
            throw e
          }
          catch (e: IOException) {
            folder?.let { deleteSocketFolder(it) }
            throw e
          }
          connect(client, stream.input, stream.output, process, stream.channel, transport.endpoint, folder)
        }
        is DapTransport.Proxied -> {
          val process = startAdapter(spec.adapterCommand, spec)
          pump(process.errorStream, ProcessOutputTypes.STDERR, output)
          val (endpoint, stream) = destroyOnFailure(process) {
            val endpoint = DapEndpoint.TokenLoopback(readProxyPort(process), transport.token)
            endpoint to open(endpoint, process)
          }
          pump(process.inputStream, ProcessOutputTypes.STDOUT, output)
          connect(client, stream.input, stream.output, process, stream.channel, endpoint, null)
        }
        is DapTransport.Existing -> {
          val stream = open(transport.endpoint, null)
          connect(client, stream.input, stream.output, null, stream.channel, transport.endpoint, null)
        }
      }
    }

    private inline fun <T> destroyOnFailure(process: Process, action: () -> T): T {
      var connected = false
      try {
        return action().also { connected = true }
      }
      finally {
        if (!connected) process.destroyForcibly()
      }
    }

    private fun startAdapter(command: List<String>, spec: DapLaunchSpec): Process {
      return GeneralCommandLine(command)
        .withWorkDirectory(spec.workingDirectory)
        .withEnvironment(spec.adapterEnvironment)
        .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.CONSOLE)
        .withCharset(StandardCharsets.UTF_8)
        .createProcess()
    }

    private fun connect(
      client: IDebugProtocolClient,
      input: InputStream,
      output: OutputStream,
      process: Process?,
      channel: Closeable?,
      endpoint: DapEndpoint?,
      socketFolder: Path?,
    ): DapConnection {
      val launcher = DSPLauncher.createClientLauncher(client, input, output)
      val listening = launcher.startListening()
      return DapConnection(launcher.remoteProxy, endpoint, process, channel, listening, socketFolder)
    }

    /** Reads the first output line of the proxy, `COBALT_DAP_PORT=<port>`, before the console takes the output. */
    private fun readProxyPort(process: Process): Int {
      val line = CompletableFuture.supplyAsync({ readLine(process.inputStream) }, AppExecutorUtil.getAppExecutorService())
      val text = try {
        line.get(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
      }
      catch (e: TimeoutException) {
        line.cancel(true)
        throw ExecutionException(CobaltDebugBundle.message("adapter.proxy.port"), e)
      }
      catch (e: java.util.concurrent.ExecutionException) {
        throw ExecutionException(CobaltDebugBundle.message("adapter.proxy.port"), e.cause ?: e)
      }
      val port = if (text != null && text.startsWith(PROXY_PORT_PREFIX)) text.removePrefix(PROXY_PORT_PREFIX).toIntOrNull() else null
      return port ?: throw ExecutionException(CobaltDebugBundle.message("adapter.proxy.port"))
    }

    /** Reads bytes up to a line feed. It reads one byte at a time, so the console gets every byte after the line. */
    private fun readLine(stream: InputStream): String? {
      val bytes = java.io.ByteArrayOutputStream()
      while (bytes.size() < MAX_PROXY_LINE) {
        val next = stream.read()
        if (next < 0) return null
        if (next == '\n'.code) break
        bytes.write(next)
      }
      return bytes.toString(StandardCharsets.UTF_8).trimEnd('\r')
    }

    /** Waits for the adapter to connect. It accepts only one connection, and the caller closes [server] after it. */
    private fun accept(server: ServerSocket, process: Process): Socket {
      server.soTimeout = (CONNECT_RETRY_MS * 5).toInt()
      val deadline = System.currentTimeMillis() + CONNECT_TIMEOUT_MS
      while (true) {
        try {
          return server.accept()
        }
        catch (e: SocketTimeoutException) {
          if (!process.isAlive) {
            throw ExecutionException(CobaltDebugBundle.message("adapter.exited", process.exitValue()))
          }
          if (System.currentTimeMillis() > deadline) {
            throw ExecutionException(CobaltDebugBundle.message("adapter.dial.timeout", server.localPort), e)
          }
        }
      }
    }

    private class DapStream(val input: InputStream, val output: OutputStream, val channel: Closeable)

    private fun open(endpoint: DapEndpoint, process: Process?): DapStream {
      val deadline = System.currentTimeMillis() + CONNECT_TIMEOUT_MS
      while (true) {
        try {
          return when (endpoint) {
            is DapEndpoint.TokenLoopback -> {
              val socket = Socket()
              try {
                socket.connect(InetSocketAddress(InetAddress.getByName(DapLaunchSpecs.LOOPBACK), endpoint.port), CONNECT_RETRY_MS.toInt() * 10)
                socket.getOutputStream().write("${endpoint.token}\n".toByteArray(StandardCharsets.US_ASCII))
              }
              catch (e: IOException) {
                socket.close()
                throw e
              }
              DapStream(socket.getInputStream(), socket.getOutputStream(), socket)
            }
            is DapEndpoint.UnixSocket -> {
              val channel = SocketChannel.open(StandardProtocolFamily.UNIX)
              try {
                channel.connect(UnixDomainSocketAddress.of(endpoint.path))
              }
              catch (e: IOException) {
                channel.close()
                throw e
              }
              DapStream(ChannelInput(channel), ChannelOutput(channel), channel)
            }
          }
        }
        catch (e: IOException) {
          if (process != null && !process.isAlive) {
            throw ExecutionException(CobaltDebugBundle.message("adapter.exited", process.exitValue()))
          }
          if (System.currentTimeMillis() > deadline) {
            throw ExecutionException(CobaltDebugBundle.message("adapter.timeout", endpoint.describe()), e)
          }
          Thread.sleep(CONNECT_RETRY_MS)
        }
      }
    }

    private fun DapEndpoint.describe(): String = when (this) {
      is DapEndpoint.TokenLoopback -> port.toString()
      is DapEndpoint.UnixSocket -> path.toString()
    }

    private fun deleteSocketFolder(folder: Path) {
      try {
        Files.deleteIfExists(folder.resolve(DapLaunchSpecs.UNIX_SOCKET_NAME))
        Files.deleteIfExists(folder)
      }
      catch (e: IOException) {
        LOG.debug(e)
      }
    }

    private fun pump(stream: InputStream, type: Key<*>, output: DapOutput) {
      AppExecutorUtil.getAppExecutorService().execute {
        try {
          InputStreamReader(stream, StandardCharsets.UTF_8).use { reader ->
            val buffer = CharArray(4096)
            while (true) {
              val count = reader.read(buffer)
              if (count < 0) {
                break
              }
              output(String(buffer, 0, count), type)
            }
          }
        }
        catch (e: IOException) {
          LOG.debug(e)
        }
      }
    }
  }
}

/**
 * `Channels.newInputStream` holds the channel lock while it blocks in a read, so a write from another thread waits.
 * DAP reads and writes at the same time, so these streams call the channel directly.
 */
private class ChannelInput(private val channel: SocketChannel) : InputStream() {
  override fun read(): Int {
    val one = ByteArray(1)
    return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
  }

  override fun read(b: ByteArray, off: Int, len: Int): Int {
    if (len == 0) return 0
    return channel.read(ByteBuffer.wrap(b, off, len))
  }

  override fun close() = channel.close()
}

private class ChannelOutput(private val channel: SocketChannel) : OutputStream() {
  override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

  override fun write(b: ByteArray, off: Int, len: Int) {
    val buffer = ByteBuffer.wrap(b, off, len)
    while (buffer.hasRemaining()) {
      channel.write(buffer)
    }
  }

  override fun close() = channel.close()
}
