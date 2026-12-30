package dev.cobalt.vscode.host

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.sun.net.httpserver.HttpServer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.SecureRandom
import java.util.HexFormat
import java.util.concurrent.ConcurrentHashMap

private const val TOKEN_BYTES = 18

/** [origin] is the part of the [url] that all pages have in common. */
internal data class PageAddress(val origin: String, val token: String) {
  val url: String get() = "$origin/$token"
}

/**
 * Gives the pages of the extensions to the browsers of this IDE. A page needs an HTTP origin, because the local server of an extension
 * can refuse to show its content in a frame of a `file:` page. Each address has a random part that other programs do not know.
 */
@Service(Service.Level.APP)
internal class WebviewPageServer : Disposable {
  private val pages = ConcurrentHashMap<String, ByteArray>()
  private val random = SecureRandom()
  private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
    createContext("/") { exchange ->
      try {
        val page = pages[exchange.requestURI.path.removePrefix("/")]
        if (exchange.requestMethod != "GET" || page == null) {
          exchange.sendResponseHeaders(404, -1)
          return@createContext
        }
        exchange.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
        exchange.responseHeaders.add("Cache-Control", "no-store")
        exchange.responseHeaders.add("Referrer-Policy", "no-referrer")
        exchange.responseHeaders.add("X-Content-Type-Options", "nosniff")
        exchange.sendResponseHeaders(200, page.size.toLong())
        exchange.responseBody.write(page)
      }
      finally {
        exchange.close()
      }
    }
    start()
  }

  fun createAddress(): PageAddress =
    PageAddress("http://127.0.0.1:${server.address.port}", HexFormat.of().formatHex(ByteArray(TOKEN_BYTES).also(random::nextBytes)))

  fun publish(address: PageAddress, html: String) {
    pages[address.token] = html.toByteArray()
  }

  fun remove(address: PageAddress) {
    pages.remove(address.token)
  }

  override fun dispose() = server.stop(0)

  companion object {
    fun getInstance(): WebviewPageServer = service()
  }
}
