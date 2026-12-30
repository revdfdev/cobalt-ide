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
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private val LOG = logger<DapConnection>()

private const val CONNECT_TIMEOUT_MS = 30_000L
private const val CONNECT_RETRY_MS = 100L
private const val EXIT_WAIT_SECONDS = 2L

/** Prints text of the adapter or the program to the console of the session. */
internal typealias DapOutput = (text: String, type: Key<*>) -> Unit

/** One DAP connection to a debug adapter, and the adapter process if Cobalt started it. */
internal class DapConnection private constructor(
  val server: IDebugProtocolServer,
  private val adapterProcess: Process?,
  private val socket: Socket?,
  private val listening: Future<Void>,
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
      socket?.close()
    }
    catch (e: IOException) {
      LOG.debug(e)
    }
    val process = adapterProcess ?: return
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
          val process = startAdapter(spec)
          pump(process.errorStream, ProcessOutputTypes.STDERR, output)
          connect(client, process.inputStream, process.outputStream, process, null)
        }
        is DapTransport.Tcp -> {
          val process = startAdapter(spec)
          pump(process.inputStream, ProcessOutputTypes.STDOUT, output)
          pump(process.errorStream, ProcessOutputTypes.STDERR, output)
          val socket = try {
            openSocket(transport.port, process)
          }
          catch (e: Throwable) {
            process.destroyForcibly()
            throw e
          }
          connect(client, socket.getInputStream(), socket.getOutputStream(), process, socket)
        }
        is DapTransport.Existing -> {
          val socket = openSocket(transport.port, null)
          connect(client, socket.getInputStream(), socket.getOutputStream(), null, socket)
        }
      }
    }

    private fun startAdapter(spec: DapLaunchSpec): Process {
      return GeneralCommandLine(spec.adapterCommand)
        .withWorkDirectory(spec.workingDirectory)
        .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.CONSOLE)
        .withCharset(StandardCharsets.UTF_8)
        .createProcess()
    }

    private fun connect(client: IDebugProtocolClient, input: InputStream, output: OutputStream, process: Process?, socket: Socket?): DapConnection {
      val launcher = DSPLauncher.createClientLauncher(client, input, output)
      val listening = launcher.startListening()
      return DapConnection(launcher.remoteProxy, process, socket, listening)
    }

    private fun openSocket(port: Int, process: Process?): Socket {
      val deadline = System.currentTimeMillis() + CONNECT_TIMEOUT_MS
      while (true) {
        val socket = Socket()
        try {
          socket.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), CONNECT_RETRY_MS.toInt() * 10)
          return socket
        }
        catch (e: IOException) {
          socket.close()
          if (process != null && !process.isAlive) {
            throw ExecutionException(CobaltDebugBundle.message("adapter.exited", process.exitValue()))
          }
          if (System.currentTimeMillis() > deadline) {
            throw ExecutionException(CobaltDebugBundle.message("adapter.timeout", port), e)
          }
          Thread.sleep(CONNECT_RETRY_MS)
        }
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
