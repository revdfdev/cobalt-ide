package dev.cobalt.vscode.ui

import com.intellij.openapi.Disposable
import com.intellij.openapi.diagnostic.logger
import com.intellij.ui.jcef.utils.JBCefStreamResourceHandler
import dev.cobalt.vscode.exthost.Webview
import dev.cobalt.vscode.exthost.localPath
import org.cef.browser.CefBrowser
import org.cef.browser.CefFrame
import org.cef.callback.CefCallback
import org.cef.handler.CefResourceHandler
import org.cef.handler.CefResourceHandlerAdapter
import org.cef.handler.CefResourceRequestHandlerAdapter
import org.cef.network.CefRequest
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path

private val LOG = logger<WebviewResources>()
private const val RESOURCE_HOST = ".vscode-resource.vscode-cdn.net"

/** VS Code never sends these addresses to the network. They stand for files of this computer. */
internal fun isWebviewResource(url: String): Boolean = parse(url)?.rawAuthority?.endsWith(RESOURCE_HOST) == true

/** Returns `null` for a file outside the [roots]. A link cannot lead out of them. */
internal fun webviewResourceFile(url: String, roots: List<Path>): Path? {
  val uri = parse(url) ?: return null
  if (uri.rawAuthority != "file+$RESOURCE_HOST" || uri.path == null) return null
  return try {
    val file = Path.of(localPath(uri.path)).toRealPath()
    file.takeIf { Files.isRegularFile(it) && roots.any { root -> Files.isDirectory(root) && file.startsWith(root.toRealPath()) } }
  }
  catch (_: IOException) {
    null
  }
  catch (_: InvalidPathException) {
    null
  }
}

private fun parse(url: String): URI? = try {
  URI(url)
}
catch (_: URISyntaxException) {
  null
}

/** Answers the requests of a page for the files that its extension allows. */
internal class WebviewResources(private val webview: Webview, private val parent: Disposable) : CefResourceRequestHandlerAdapter() {
  override fun getResourceHandler(browser: CefBrowser?, frame: CefFrame?, request: CefRequest): CefResourceHandler {
    val file = webviewResourceFile(request.url, webview.options.localRoots)
    if (file == null) {
      LOG.info("The page ${webview.viewType} cannot read ${request.url.substringBefore('?')}")
      return Refusal
    }
    return JBCefStreamResourceHandler(Files.newInputStream(file), mimeType(file.fileName.toString()), parent, mapOf("Access-Control-Allow-Origin" to "*"))
  }

  private object Refusal : CefResourceHandlerAdapter() {
    override fun processRequest(request: CefRequest, callback: CefCallback): Boolean {
      callback.cancel()
      return false
    }
  }
}

internal fun mimeType(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
  "html", "htm" -> "text/html"
  "js", "mjs", "cjs" -> "text/javascript"
  "css" -> "text/css"
  "json", "map" -> "application/json"
  "svg" -> "image/svg+xml"
  "png" -> "image/png"
  "jpg", "jpeg" -> "image/jpeg"
  "gif" -> "image/gif"
  "webp" -> "image/webp"
  "ico" -> "image/x-icon"
  "woff2" -> "font/woff2"
  "woff" -> "font/woff"
  "ttf" -> "font/ttf"
  "wasm" -> "application/wasm"
  "mp3" -> "audio/mpeg"
  "wav" -> "audio/wav"
  "mp4" -> "video/mp4"
  "txt", "md" -> "text/plain"
  else -> "application/octet-stream"
}
