package dev.cobalt.vscode.exthost

import com.intellij.openapi.diagnostic.logger
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.HexFormat

private val LOG = logger<HostChannel>()
private const val TOKEN_BYTES = 32
private const val TOKEN_TIMEOUT_MS = 5_000

/**
 * Waits for the extension host on a port of this computer. The host needs a named pipe on Windows, and Java cannot open one.
 * So a small script in the host connects to the port on each system. The token keeps other programs out.
 */
internal class HostChannel : AutoCloseable {
  private val token = HexFormat.of().formatHex(ByteArray(TOKEN_BYTES).also { SecureRandom().nextBytes(it) })
  private val server = ServerSocketChannel.open().bind(InetSocketAddress(InetAddress.getLoopbackAddress(), 0))

  fun environment(bootstrap: Path): Map<String, String> = mapOf(
    "COBALT_HOST_PORT" to (server.localAddress as InetSocketAddress).port.toString(),
    "COBALT_HOST_TOKEN" to token,
    "COBALT_HOST_BOOTSTRAP" to bootstrap.toString(),
    "VSCODE_EXTHOST_IPC_HOOK" to "cobalt",
  )

  /** Blocks until the extension host connects. Fails when another thread closes this channel. */
  fun accept(): SocketChannel {
    while (true) {
      val channel = server.accept()
      if (hasToken(channel)) return channel
      LOG.warn("An unknown program connected to the port of the extension host")
      channel.close()
    }
  }

  private fun hasToken(channel: SocketChannel): Boolean {
    val socket = channel.socket()
    return try {
      socket.soTimeout = TOKEN_TIMEOUT_MS
      val received = socket.getInputStream().readNBytes(token.length)
      socket.soTimeout = 0
      MessageDigest.isEqual(received, token.toByteArray())
    }
    catch (_: SocketTimeoutException) {
      false
    }
    catch (_: IOException) {
      false
    }
  }

  override fun close() = server.close()

  companion object {
    fun writeLauncher(folder: Path): Path {
      val script = HostChannel::class.java.classLoader.getResourceAsStream("host/launcher.mjs")?.use { it.readAllBytes() } ?: error("host/launcher.mjs is missing")
      return Files.write(folder.resolve("launcher.mjs"), script)
    }
  }
}
