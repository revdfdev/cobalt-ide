package dev.cobalt.db.client

import java.net.Socket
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
