package dev.cobalt.vscode.host

import com.intellij.openapi.Disposable
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindowManager
import dev.cobalt.vscode.store.InstalledVsCodeExtension
import javax.swing.SwingUtilities

private const val HOST_TOOL_WINDOW_ID = "OSS AI Host"

internal interface WebviewContainer {
  fun showWebview(viewId: String, html: String)
  fun postMessage(viewId: String, messageJson: String)
}

/** Connects the tool window that manages the extensions with the one that shows their views. Use the listeners only on the EDT. */
@Service(Service.Level.PROJECT)
internal class VsCodeHostService(private val project: Project) : Disposable {
  var logListener: ((String) -> Unit)? = null
  var webviewContainer: WebviewContainer? = null

  private val runner = VsCodeHostRunner(
    project = project,
    onLog = { line -> onEdt { logListener?.invoke(line) } },
    onWebviewHtml = { viewId, html -> onEdt { showWebview(viewId, html) } },
    onWebviewPostMessage = { viewId, messageJson -> onEdt { webviewContainer?.postMessage(viewId, messageJson) } },
  )

  init {
    Disposer.register(this, runner)
  }

  fun start(extension: InstalledVsCodeExtension) = runner.start(extension)

  fun stop() = runner.stop()

  fun sendWebviewMessage(viewId: String, messageJson: String) = runner.sendWebviewMessage(viewId, messageJson)

  private fun showWebview(viewId: String, html: String) {
    val toolWindow = ToolWindowManager.getInstance(project).getToolWindow(HOST_TOOL_WINDOW_ID) ?: return
    // The content manager creates the container when the user did not open the tool window yet.
    toolWindow.contentManager
    webviewContainer?.showWebview(viewId, html)
    toolWindow.show()
  }

  private fun onEdt(action: () -> Unit) {
    SwingUtilities.invokeLater {
      if (!project.isDisposed) action()
    }
  }

  override fun dispose() = Unit

  companion object {
    fun getInstance(project: Project): VsCodeHostService = project.service()
  }
}
