package dev.cobalt.vscode.host

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Serves local extension assets to JCEF webviews over 127.0.0.1 with a random
 * per-session token prefix and strict canonical path-traversal validation.
 */
internal class VsCodeWebviewServer(private val rootDir: Path) : AutoCloseable {
  private val token: String = randomToken()
  private val pageToken: String = randomToken()
  private val pages = ConcurrentHashMap<String, ByteArray>()
  private val nextPageVersion = AtomicInteger()
  private val canonicalRoot: Path = rootDir.toAbsolutePath().normalize()
  private val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)

  val baseUrl: String get() = "http://127.0.0.1:${server.address.port}/$token"

  init {
    val prefix = "/$token/"
    server.createContext(prefix) { exchange ->
      try {
        if (exchange.requestMethod != "GET" && exchange.requestMethod != "HEAD") {
          exchange.sendResponseHeaders(405, -1)
          return@createContext
        }
        val rawPath = exchange.requestURI.rawPath.removePrefix(prefix)
        val decoded = URLDecoder.decode(rawPath, StandardCharsets.UTF_8)
        val target = canonicalRoot.resolve(decoded).normalize()
        if (!target.startsWith(canonicalRoot) || !Files.isRegularFile(target)) {
          exchange.sendResponseHeaders(404, -1)
          return@createContext
        }
        val bytes = Files.readAllBytes(target)
        exchange.responseHeaders.add("Content-Type", mimeType(target.fileName.toString()))
        exchange.responseHeaders.add("Access-Control-Allow-Origin", "*")
        exchange.responseHeaders.add("Referrer-Policy", "no-referrer")
        exchange.responseHeaders.add("X-Content-Type-Options", "nosniff")
        exchange.sendResponseHeaders(200, if (exchange.requestMethod == "HEAD") -1 else bytes.size.toLong())
        if (exchange.requestMethod == "GET") {
          exchange.responseBody.use { it.write(bytes) }
        }
      } finally {
        exchange.close()
      }
    }
    val pagePrefix = "/$pageToken/"
    server.createContext(pagePrefix) { exchange ->
      try {
        val viewId = URLDecoder.decode(exchange.requestURI.rawPath.removePrefix(pagePrefix), StandardCharsets.UTF_8)
        val page = pages[viewId]
        if (exchange.requestMethod != "GET" || page == null) {
          exchange.sendResponseHeaders(404, -1)
          return@createContext
        }
        exchange.responseHeaders.add("Content-Type", mimeType("index.html"))
        exchange.responseHeaders.add("Cache-Control", "no-store")
        exchange.responseHeaders.add("Referrer-Policy", "no-referrer")
        exchange.responseHeaders.add("X-Content-Type-Options", "nosniff")
        exchange.sendResponseHeaders(200, page.size.toLong())
        exchange.responseBody.use { it.write(page) }
      }
      finally {
        exchange.close()
      }
    }
    server.start()
  }

  /**
   * Returns the address of the page. A page needs an HTTP origin, because the local server of an extension
   * can refuse to show its content in a frame of a `file:` page.
   */
  fun publishPage(viewId: String, html: String): String {
    pages[viewId] = html.toByteArray(StandardCharsets.UTF_8)
    val path = URLEncoder.encode(viewId, StandardCharsets.UTF_8)
    return "http://127.0.0.1:${server.address.port}/$pageToken/$path?version=${nextPageVersion.incrementAndGet()}"
  }

  private fun randomToken(): String {
    val bytes = ByteArray(18).also { SecureRandom().nextBytes(it) }
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
  }

  override fun close() {
    runCatching { server.stop(0) }
  }

  private fun mimeType(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
    "html", "htm" -> "text/html; charset=utf-8"
    "js", "mjs", "cjs" -> "application/javascript; charset=utf-8"
    "css" -> "text/css; charset=utf-8"
    "json", "map" -> "application/json; charset=utf-8"
    "svg" -> "image/svg+xml"
    "png" -> "image/png"
    "jpg", "jpeg" -> "image/jpeg"
    "webp" -> "image/webp"
    "woff2" -> "font/woff2"
    "woff" -> "font/woff"
    "ttf" -> "font/ttf"
    else -> "application/octet-stream"
  }
}
