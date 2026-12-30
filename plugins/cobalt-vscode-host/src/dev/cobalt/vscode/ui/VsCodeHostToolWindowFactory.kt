package dev.cobalt.vscode.ui

import com.intellij.openapi.Disposable
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.components.JBPanelWithEmptyText
import com.intellij.ui.components.JBTabbedPane
import com.intellij.ui.content.ContentFactory
import com.intellij.ui.jcef.JBCefApp
import com.intellij.ui.jcef.JBCefBrowser
import com.intellij.ui.jcef.JBCefJSQuery
import dev.cobalt.vscode.CobaltVsCodeBundle
import dev.cobalt.vscode.host.VsCodeHostService
import dev.cobalt.vscode.host.WebviewContainer
import dev.cobalt.vscode.host.WebviewId
import java.awt.BorderLayout

/** Shows the views of the extensions that run. [VsCodeExtensionsToolWindowFactory] manages the extensions. */
class VsCodeHostToolWindowFactory : ToolWindowFactory, DumbAware {
  override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
    val panel = VsCodeHostPanel(project)
    val content = ContentFactory.getInstance().createContent(panel, "", false)
    Disposer.register(content, panel)
    toolWindow.contentManager.addContent(content)
  }
}

private data class WebviewBrowser(val browser: JBCefBrowser, val bridge: String)

private val HEAD_START = Regex("<head(\\s[^>]*)?>", RegexOption.IGNORE_CASE)
private val HTML_START = Regex("<html(\\s[^>]*)?>", RegexOption.IGNORE_CASE)
private val DOCTYPE = Regex("<!doctype[^>]*>", RegexOption.IGNORE_CASE)

/**
 * The page calls `acquireVsCodeApi` while it loads, so the bridge must be the first script.
 * It must also come before a `Content-Security-Policy` tag, because such a tag blocks the inline scripts after it.
 */
private fun insertBridge(html: String, bridge: String): String {
  val start = HEAD_START.find(html) ?: HTML_START.find(html) ?: DOCTYPE.find(html)
  val offset = start?.range?.last?.plus(1) ?: 0
  return html.substring(0, offset) + bridge + html.substring(offset)
}

private class VsCodeHostPanel(project: Project) : JBPanelWithEmptyText(BorderLayout()), WebviewContainer, Disposable {
  private val service = VsCodeHostService.getInstance(project)
  private val webviewTabs = JBTabbedPane()
  private val browsers = LinkedHashMap<WebviewId, WebviewBrowser>()

  init {
    withEmptyText(CobaltVsCodeBundle.message(if (JBCefApp.isSupported()) "vscode.views.empty" else "vscode.jcef.unavailable"))
    service.webviewContainer = this
  }

  override fun showWebview(id: WebviewId, title: String, html: String) {
    if (!JBCefApp.isSupported()) return
    if (componentCount == 0) add(webviewTabs, BorderLayout.CENTER)
    val (browser, bridge) = browsers.getOrPut(id) {
      val b = JBCefBrowser()
      val query = JBCefJSQuery.create(b as com.intellij.ui.jcef.JBCefBrowserBase)
      query.addHandler { payload ->
        service.sendWebviewMessage(id, payload)
        null
      }
      Disposer.register(this, b)
      webviewTabs.addTab(title, b.component)
      WebviewBrowser(b, """
        <script>
        (function() {
          var state;
          var api = {
            postMessage: function(msg) { ${query.inject("JSON.stringify(msg)")} },
            getState: function() { return state; },
            setState: function(s) { state = s; return s; }
          };
          window.acquireVsCodeApi = function() { return api; };
          document.addEventListener('DOMContentLoaded', function() {
            document.body.classList.add('${webviewThemeClass()}');
            document.body.dataset.vscodeThemeKind = '${webviewThemeClass()}';
          });
        })();
        </script>
      """.trimIndent())
    }
    service.publishPage(id, insertBridge(html, webviewThemeStyle() + bridge))?.let(browser::loadURL)
    revalidate()
    repaint()
  }

  override fun selectWebview(id: WebviewId) {
    browsers[id]?.let { webviewTabs.selectedComponent = it.browser.component }
  }

  override fun closeWebview(id: WebviewId) {
    val browser = browsers.remove(id)?.browser ?: return
    webviewTabs.remove(browser.component)
    Disposer.dispose(browser)
    // The empty text shows only when the panel has no child.
    if (browsers.isEmpty()) removeAll()
    revalidate()
    repaint()
  }

  override fun closeWebviews(extensionId: String) {
    browsers.keys.filter { it.extensionId == extensionId }.forEach(::closeWebview)
  }

  override fun postMessage(id: WebviewId, messageJson: String) {
    val browser = browsers[id]?.browser ?: return
    // As in VS Code, a host message has the origin of the page. Some pages reject a message with a different origin.
    val event = "new MessageEvent('message', { data: $messageJson, origin: window.origin, source: window })"
    browser.cefBrowser.executeJavaScript("window.dispatchEvent($event);", "", 0)
  }

  override fun dispose() {
    service.webviewContainer = null
    browsers.clear()
  }
}
