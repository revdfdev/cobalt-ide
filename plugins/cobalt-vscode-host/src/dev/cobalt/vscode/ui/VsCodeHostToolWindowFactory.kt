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
import java.awt.BorderLayout

/** Shows the views of the extension that runs. [VsCodeExtensionsToolWindowFactory] manages the extensions. */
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
  private val browsers = LinkedHashMap<String, WebviewBrowser>()

  init {
    withEmptyText(CobaltVsCodeBundle.message(if (JBCefApp.isSupported()) "vscode.views.empty" else "vscode.jcef.unavailable"))
    service.webviewContainer = this
  }

  override fun showWebview(viewId: String, html: String) {
    if (!JBCefApp.isSupported()) return
    if (componentCount == 0) add(webviewTabs, BorderLayout.CENTER)
    val (browser, bridge) = browsers.getOrPut(viewId) {
      val b = JBCefBrowser()
      val query = JBCefJSQuery.create(b as com.intellij.ui.jcef.JBCefBrowserBase)
      query.addHandler { payload ->
        service.sendWebviewMessage(viewId, payload)
        null
      }
      Disposer.register(this, b)
      webviewTabs.addTab(viewId, b.component)
      WebviewBrowser(b, """
        <script>
        window.acquireVsCodeApi = function() {
          return {
            postMessage: function(msg) { ${query.inject("JSON.stringify(msg)")} },
            getState: function() { return undefined; },
            setState: function(s) { return s; }
          };
        };
        </script>
      """.trimIndent())
    }
    browser.loadHTML(insertBridge(html, bridge))
    webviewTabs.selectedComponent = browser.component
    revalidate()
    repaint()
  }

  override fun postMessage(viewId: String, messageJson: String) {
    val browser = browsers[viewId]?.browser ?: return
    browser.cefBrowser.executeJavaScript("window.dispatchEvent(new MessageEvent('message', { data: $messageJson }));", "", 0)
  }

  override fun dispose() {
    service.webviewContainer = null
    browsers.clear()
  }
}
