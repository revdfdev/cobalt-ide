package dev.cobalt.vscode.host

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindowManager
import dev.cobalt.ai.account.AiProvider
import dev.cobalt.ai.account.WindowAccountListener
import dev.cobalt.vscode.CobaltVsCodeBundle
import dev.cobalt.vscode.store.InstalledVsCodeExtension
import javax.swing.SwingUtilities

private const val HOST_TOOL_WINDOW_ID = "OSS AI Host"

/** Other extensions can start Claude Code too, so they get the Claude account. */
internal fun accountProvider(extensionId: String): AiProvider =
  if (extensionId.equals("google.google-antigravity", ignoreCase = true)) AiProvider.ANTIGRAVITY else AiProvider.CLAUDE

internal interface WebviewContainer {
  fun showWebview(viewId: String, title: String, html: String)
  fun selectWebview(viewId: String)
  fun closeWebview(viewId: String)
  fun closeAllWebviews()
  fun postMessage(viewId: String, messageJson: String)
}

internal interface HostListener {
  fun logged(line: String)
  fun stateChanged()
}

/** The state of the extension that the user started last in this project. */
internal sealed interface HostState {
  data object Stopped : HostState
  data class Starting(val extensionId: String) : HostState
  data class Active(val extensionId: String, val activationMilliseconds: Long) : HostState
  data class Failed(val extensionId: String, val reason: String) : HostState
}

/** Connects the tool window that manages the extensions with the one that shows their views. Use the listeners and the state only on the EDT. */
@Service(Service.Level.PROJECT)
internal class VsCodeHostService(private val project: Project) : Disposable, VsCodeHostRunner.Listener {
  var hostListener: HostListener? = null
  var webviewContainer: WebviewContainer? = null
  var state: HostState = HostState.Stopped
    private set(value) {
      field = value
      hostListener?.stateChanged()
    }

  private val runner = VsCodeHostRunner(project, this)

  @Volatile
  private var startedExtension: InstalledVsCodeExtension? = null

  init {
    Disposer.register(this, runner)
    ApplicationManager.getApplication().messageBus.connect(this).subscribe(WindowAccountListener.TOPIC, WindowAccountListener { changedProject, provider, isDifferent ->
      if (changedProject == project && isDifferent) restartWithNewAccount(provider)
    })
  }

  private fun restartWithNewAccount(provider: AiProvider) {
    val extension = startedExtension ?: return
    if (state !is HostState.Starting && state !is HostState.Active || accountProvider(extension.id) != provider) return
    ApplicationManager.getApplication().executeOnPooledThread { start(extension) }
  }

  fun start(extension: InstalledVsCodeExtension) {
    startedExtension = extension
    onEdt {
      webviewContainer?.closeAllWebviews()
      state = HostState.Starting(extension.id)
    }
    try {
      runner.start(extension)
    }
    catch (e: Exception) {
      activationFailed(extension.id, e.message ?: e.javaClass.simpleName)
    }
  }

  fun stop() {
    runner.stop()
    onEdt {
      webviewContainer?.closeAllWebviews()
      state = HostState.Stopped
    }
  }

  /** Returns `null` if no extension runs. */
  fun publishPage(viewId: String, html: String): String? = runner.publishPage(viewId, html)

  fun sendWebviewMessage(viewId: String, messageJson: String): Unit = runner.sendWebviewMessage(viewId, messageJson)

  override fun log(line: String): Unit = onEdt { hostListener?.logged(line) }

  override fun activated(extensionId: String, milliseconds: Long): Unit = onEdt { state = HostState.Active(extensionId, milliseconds) }

  override fun activationFailed(extensionId: String, reason: String): Unit = onEdt { state = HostState.Failed(extensionId, reason) }

  override fun exited(exitCode: Int): Unit = onEdt {
    hostListener?.logged(CobaltVsCodeBundle.message("vscode.status.exited", exitCode))
    webviewContainer?.closeAllWebviews()
    if (state !is HostState.Failed) state = HostState.Stopped
  }

  override fun webviewHtml(viewId: String, title: String, html: String): Unit = onEdt {
    val toolWindow = ToolWindowManager.getInstance(project).getToolWindow(HOST_TOOL_WINDOW_ID) ?: return@onEdt
    // The content manager creates the container when the user did not open the tool window yet.
    toolWindow.contentManager
    webviewContainer?.showWebview(viewId, title, html)
    toolWindow.show()
  }

  override fun webviewShow(viewId: String): Unit = onEdt { webviewContainer?.selectWebview(viewId) }

  override fun webviewDispose(viewId: String): Unit = onEdt { webviewContainer?.closeWebview(viewId) }

  override fun webviewPostMessage(viewId: String, messageJson: String): Unit = onEdt { webviewContainer?.postMessage(viewId, messageJson) }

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
