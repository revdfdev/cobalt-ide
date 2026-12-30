package dev.cobalt.db.client

import java.net.InetAddress
import java.net.Socket
import java.net.UnknownHostException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Starts TLS on a connected socket and checks that the certificate belongs to [host].
 * A plain [SSLSocketFactory] socket accepts a trusted certificate of any host.
 */
internal fun Socket.startTls(host: String, port: Int): SSLSocket {
  val socket = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(this, host, port, true) as SSLSocket
  socket.sslParameters = socket.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
  socket.startHandshake()
  return socket
}

/**
 * A client sends a password as plain text only over TLS or to this machine.
 * [peer] is the connected address. Without it, the check resolves [host].
 */
internal fun requireCleartextAllowed(product: String, useTls: Boolean, host: String, peer: InetAddress? = null) {
  if (useTls) return
  val loopback = peer?.isLoopbackAddress ?: try {
    InetAddress.getAllByName(host).all { it.isLoopbackAddress }
  }
  catch (_: UnknownHostException) {
    false
  }
  if (!loopback) error("$product sends the password as plain text. Enable TLS to send it to a remote server.")
}
