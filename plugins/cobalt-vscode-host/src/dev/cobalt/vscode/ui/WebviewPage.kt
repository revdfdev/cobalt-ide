package dev.cobalt.vscode.ui

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import com.intellij.ide.ui.LafManagerListener
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.NlsContexts
import com.intellij.ui.components.JBPanelWithEmptyText
import com.intellij.ui.jcef.JBCefApp
import com.intellij.ui.jcef.JBCefBrowser
import com.intellij.ui.jcef.JBCefBrowserBase
import com.intellij.ui.jcef.JBCefJSQuery
import com.intellij.util.concurrency.annotations.RequiresEdt
import com.intellij.util.ui.UIUtil
import dev.cobalt.vscode.CobaltVsCodeBundle
import dev.cobalt.vscode.exthost.Webview
import dev.cobalt.vscode.exthost.objects
import dev.cobalt.vscode.exthost.string
import dev.cobalt.vscode.host.WebviewPageServer
import org.cef.browser.CefBrowser
import org.cef.browser.CefFrame
import org.cef.handler.CefLifeSpanHandlerAdapter
import org.cef.handler.CefRequestHandlerAdapter
import org.cef.handler.CefResourceRequestHandler
import org.cef.misc.BoolRef
import org.cef.network.CefRequest
import java.awt.BorderLayout
import java.util.Base64

private val HEAD_START = Regex("<head(\\s[^>]*)?>", RegexOption.IGNORE_CASE)
private val HTML_START = Regex("<html(\\s[^>]*)?>", RegexOption.IGNORE_CASE)
private val DOCTYPE = Regex("<!doctype[^>]*>", RegexOption.IGNORE_CASE)

/**
 * The page calls `acquireVsCodeApi` while it loads, so the bridge must be the first script.
 * It must also come before a `Content-Security-Policy` tag, because such a tag blocks the inline scripts after it.
 */
internal fun insertBridge(html: String, bridge: String): String {
  val start = HEAD_START.find(html) ?: HTML_START.find(html) ?: DOCTYPE.find(html)
  val offset = start?.range?.last?.plus(1) ?: 0
  return html.substring(0, offset) + bridge + html.substring(offset)
}

/** Shows one page of an extension in a browser. The browser starts with the first content. */
internal class WebviewPage(val webview: Webview) : JBPanelWithEmptyText(BorderLayout()), Disposable {
  private var browser: JBCefBrowser? = null
  private var query: JBCefJSQuery? = null
  private val address = WebviewPageServer.getInstance().createAddress()
  private var state = webview.savedState
  /** The messages that came before the page can receive them. */
  private val waitingMessages = mutableListOf<String>()
  private var isLoaded = false
  private var loadNumber = 0

  init {
    withEmptyText(CobaltVsCodeBundle.message(if (JBCefApp.isSupported()) "vscode.view.loading" else "vscode.jcef.unavailable"))
    ApplicationManager.getApplication().messageBus.connect(this).subscribe(LafManagerListener.TOPIC, LafManagerListener { updateTheme() })
  }

  @RequiresEdt
  fun setHtml(html: String) {
    if (!JBCefApp.isSupported()) return
    val browser = browser ?: createBrowser()
    isLoaded = false
    loadNumber++
    WebviewPageServer.getInstance().publish(address, insertBridge(html, webviewThemeStyle() + bridge()))
    browser.loadURL("${address.url}?version=$loadNumber")
  }

  /** [json] can hold references to the [buffers]. */
  @RequiresEdt
  fun postMessage(json: String, buffers: List<ByteArray>) {
    val encodedBuffers = buffers.joinToString(",") { "'${Base64.getEncoder().encodeToString(it)}'" }
    val script = "window.__cobaltReceive(${JsonPrimitive(json)}, [$encodedBuffers]);"
    if (isLoaded) run(script) else waitingMessages.add(script)
  }

  @RequiresEdt
  fun showError(@NlsContexts.StatusText text: String) {
    emptyText.text = text
    repaint()
  }

  fun focusPage() {
    browser?.cefBrowser?.setFocus(true)
    browser?.component?.requestFocusInWindow()
  }

  private fun createBrowser(): JBCefBrowser {
    val newBrowser = JBCefBrowser()
    Disposer.register(this, newBrowser)
    val client = newBrowser.jbCefClient
    client.addRequestHandler(object : CefRequestHandlerAdapter() {
      /** The bridge handles each link. So a page can only load itself, and its frames can load what its policy allows. */
      override fun onBeforeBrowse(browser: CefBrowser, frame: CefFrame, request: CefRequest, isUserGesture: Boolean, isRedirect: Boolean): Boolean =
        frame.isMain && !request.url.startsWith(address.url)

      override fun getResourceRequestHandler(
        browser: CefBrowser?, frame: CefFrame?, request: CefRequest, isNavigation: Boolean, isDownload: Boolean, requestInitiator: String?, disableDefaultHandling: BoolRef?,
      ): CefResourceRequestHandler? = if (isWebviewResource(request.url)) WebviewResources(webview, this@WebviewPage) else null
    }, newBrowser.cefBrowser)
    client.addLifeSpanHandler(object : CefLifeSpanHandlerAdapter() {
      override fun onBeforePopup(browser: CefBrowser?, frame: CefFrame?, targetUrl: String?, targetFrameName: String?): Boolean {
        targetUrl?.let(webview::linkClicked)
        return true
      }
    }, newBrowser.cefBrowser)
    // Only the page itself can talk to the extension, not a frame in it.
    val newQuery = JBCefJSQuery.create(newBrowser as JBCefBrowserBase, JBCefJSQuery.FramePolicy.mainFrameOf(address.origin))
    newQuery.addHandler { request: String ->
      val message = JsonParser.parseString(request).asJsonObject
      ApplicationManager.getApplication().invokeLater({ received(message) }, { Disposer.isDisposed(this) })
      null
    }
    browser = newBrowser
    query = newQuery
    add(newBrowser.component, BorderLayout.CENTER)
    revalidate()
    return newBrowser
  }

  private fun received(message: JsonObject) {
    when (message.string("channel")) {
      "message" -> webview.received(message.string("data") ?: "null", message.getAsJsonArray("buffers").map { Base64.getDecoder().decode(it.asString) })
      "state" -> message.string("data")?.let {
        state = it
        webview.stateChanged(it)
      }
      "link" -> message.string("data")?.let(webview::linkClicked)
      "loaded" -> if (message.get("data")?.asString == loadNumber.toString()) {
        isLoaded = true
        waitingMessages.forEach(::run)
        waitingMessages.clear()
      }
    }
  }

  private fun run(script: String) {
    browser?.cefBrowser?.executeJavaScript(script, "", 0)
  }

  private fun updateTheme() {
    if (browser == null) return
    run("window.__cobaltTheme(${JsonPrimitive(webviewThemeCss())}, '${webviewThemeClass()}');")
  }

  private fun bridge(): String {
    val script = WebviewPage::class.java.classLoader.getResourceAsStream("host/webview-bridge.js")?.use { String(it.readAllBytes()) } ?: error("host/webview-bridge.js is missing")
    val values = JsonObject().apply {
      addProperty("state", state)
      addProperty("load", loadNumber.toString())
      addProperty("theme", webviewThemeClass())
    }
    // The page is HTML, so the text must not close the script tag.
    val safeValues = values.toString().replace("<", "\\u003c")
    return "<script>(${script.trim().removeSuffix(";")})($safeValues, function(request) { ${checkNotNull(query).inject("request")} });</script>"
  }

  override fun dispose() {
    WebviewPageServer.getInstance().remove(address)
    removeAll()
  }
}
