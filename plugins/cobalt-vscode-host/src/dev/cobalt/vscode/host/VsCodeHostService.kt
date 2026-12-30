package dev.cobalt.vscode.host

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.components.serviceIfCreated
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import dev.cobalt.ai.account.AiProvider
import dev.cobalt.ai.account.WindowAccountListener
import dev.cobalt.vscode.CobaltVsCodeBundle
import dev.cobalt.vscode.store.InstalledVsCodeExtension
import java.util.concurrent.ConcurrentHashMap
import javax.swing.SwingUtilities

private const val HOST_TOOL_WINDOW_ID = "OSS AI Host"
private const val MAX_KEPT_LOG_LINES = 1_000

/** Other extensions can start Claude Code too, so they get the Claude account. */
internal fun accountProvider(extensionId: String): AiProvider =
  if (extensionId.equals("google.google-antigravity", ignoreCase = true)) AiProvider.ANTIGRAVITY else AiProvider.CLAUDE

/** Two extensions can use the same [viewId]. */
internal data class WebviewId(val extensionId: String, val viewId: String)

internal interface WebviewContainer {
  fun showWebview(id: WebviewId, title: String, html: String)
  fun selectWebview(id: WebviewId)
  fun closeWebview(id: WebviewId)
  fun closeWebviews(extensionId: String)
  fun postMessage(id: WebviewId, messageJson: String)
}

internal interface HostListener {
  fun logged(line: String)
  fun stateChanged(extensionId: String, state: HostState)
}

internal sealed interface HostState {
  data object Stopped : HostState
  data object Starting : HostState
  data class Active(val activationMilliseconds: Long) : HostState
  data class Failed(val reason: String) : HostState
}

/**
 * Runs the extensions of one window. Each extension has its own process.
 * Connects the tool window that manages the extensions with the one that shows their views. Use the listeners and the state only on the EDT.
 */
@Service(Service.Level.PROJECT)
internal class VsCodeHostService(private val project: Project) : Disposable {
  private data class Page(val title: String, val html: String)

  private val hosts = ConcurrentHashMap<String, ExtensionHost>()
  /** The pages of the extensions that started before the user opened the tool window. A browser needs much memory, so it waits. */
  private val waitingPages = LinkedHashMap<WebviewId, Page>()
  private val keptLog = ArrayDeque<String>()
  private var isDisposed = false

  /** Gets the log lines that came before it, so the user sees why an extension did not start with the project. */
  var hostListener: HostListener? = null
    set(value) {
      field = value
      if (value != null) keptLog.forEach(value::logged)
    }

  var webviewContainer: WebviewContainer? = null
    set(value) {
      field = value
      if (value == null) return
      val pages = waitingPages.toMap()
      waitingPages.clear()
      for ((id, page) in pages) value.showWebview(id, page.title, page.html)
    }

  init {
    ApplicationManager.getApplication().messageBus.connect(this).subscribe(WindowAccountListener.TOPIC, WindowAccountListener { changedProject, provider, isDifferent ->
      if (changedProject == project && isDifferent) restartWithNewAccount(provider)
    })
  }

  private fun restartWithNewAccount(provider: AiProvider) {
    for (host in hosts.values) {
      if (accountProvider(host.extensionId) != provider) continue
      ApplicationManager.getApplication().executeOnPooledThread { host.restart() }
    }
  }

  fun state(extensionId: String): HostState = hosts[extensionId]?.state ?: HostState.Stopped

  @RequiresBackgroundThread
  fun start(extension: InstalledVsCodeExtension) {
    StoppedExtensions.getInstance(project).setStopped(extension.id, false)
    host(extension.id)?.start(extension, opensToolWindow = true)
  }

  /** Does nothing for an extension that the user stopped or already started. The tool window stays closed. */
  @RequiresBackgroundThread
  fun startWithProject(extension: InstalledVsCodeExtension) {
    host(extension.id)?.startWithProject(extension)
  }

  /** The extension also stays stopped when the project opens again. */
  @RequiresBackgroundThread
  fun stop(extensionId: String) {
    StoppedExtensions.getInstance(project).setStopped(extensionId, true)
    hosts[extensionId]?.stop()
  }

  @Synchronized
  private fun host(extensionId: String): ExtensionHost? =
    if (isDisposed) null else hosts.computeIfAbsent(extensionId, ::ExtensionHost)

  /** Returns `null` if the extension does not run. */
  fun publishPage(id: WebviewId, html: String): String? = hosts[id.extensionId]?.runner?.publishPage(id.viewId, html)

  fun sendWebviewMessage(id: WebviewId, messageJson: String) {
    hosts[id.extensionId]?.runner?.sendWebviewMessage(id.viewId, messageJson)
  }

  private fun showPage(id: WebviewId, page: Page, opensToolWindow: Boolean, isSelected: Boolean) {
    val toolWindow = ToolWindowManager.getInstance(project).getToolWindow(HOST_TOOL_WINDOW_ID) ?: return
    // The content manager creates the container when the user did not open the tool window yet.
    if (opensToolWindow) toolWindow.contentManager
    val container = webviewContainer
    if (container == null) waitingPages[id] = page else container.showWebview(id, page.title, page.html)
    if (isSelected) container?.selectWebview(id)
    if (opensToolWindow) toolWindow.show()
  }

  private fun closeWebviews(extensionId: String) {
    waitingPages.keys.removeAll { it.extensionId == extensionId }
    webviewContainer?.closeWebviews(extensionId)
  }

  private fun keepLog(line: String) {
    keptLog.addLast(line)
    if (keptLog.size > MAX_KEPT_LOG_LINES) keptLog.removeFirst()
    hostListener?.logged(line)
  }

  private fun onEdt(action: () -> Unit) {
    SwingUtilities.invokeLater {
      if (!project.isDisposed) action()
    }
  }

  @Synchronized
  override fun dispose() {
    isDisposed = true
    hosts.values.forEach { it.runner.dispose() }
  }

  /** Runs one extension. The lock keeps a start and a stop in the order of the calls. */
  private inner class ExtensionHost(val extensionId: String) : VsCodeHostRunner.Listener {
    val runner = VsCodeHostRunner(project, this)

    var state: HostState = HostState.Stopped
      private set(value) {
        field = value
        hostListener?.stateChanged(extensionId, value)
      }

    @Volatile
    private var startedExtension: InstalledVsCodeExtension? = null
    @Volatile
    private var opensToolWindow = false
    /** The first page after a start by the user comes to the front. Later pages must not hide the tab that the user reads. */
    @Volatile
    private var selectsNextPage = false

    @Synchronized
    fun start(extension: InstalledVsCodeExtension, opensToolWindow: Boolean) {
      startedExtension = extension
      this.opensToolWindow = opensToolWindow
      selectsNextPage = opensToolWindow
      onEdt {
        closeWebviews(extensionId)
        state = HostState.Starting
      }
      try {
        runner.start(extension)
      }
      catch (e: Exception) {
        activationFailed(extensionId, e.message ?: e.javaClass.simpleName)
      }
    }

    @Synchronized
    fun startWithProject(extension: InstalledVsCodeExtension) {
      if (startedExtension == null && StoppedExtensions.getInstance(project).startsWithProject(extension)) start(extension, opensToolWindow = false)
    }

    @Synchronized
    fun restart() {
      startedExtension?.let { start(it, opensToolWindow) }
    }

    /** Returns `true` if the extension ran. */
    @Synchronized
    fun stop(waitsForExit: Boolean = false): Boolean {
      val isStarted = startedExtension != null
      startedExtension = null
      runner.stop(waitsForExit)
      onEdt {
        closeWebviews(extensionId)
        state = HostState.Stopped
      }
      return isStarted
    }

    override fun log(line: String) {
      val name = startedExtension?.displayName ?: extensionId
      onEdt { keepLog("[$name] $line") }
    }

    override fun activated(extensionId: String, milliseconds: Long): Unit = onEdt { state = HostState.Active(milliseconds) }

    override fun activationFailed(extensionId: String, reason: String) {
      startedExtension = null
      onEdt { state = HostState.Failed(reason) }
    }

    override fun exited(exitCode: Int) {
      log(CobaltVsCodeBundle.message("vscode.status.exited", exitCode))
      startedExtension = null
      onEdt {
        closeWebviews(extensionId)
        if (state !is HostState.Failed) state = HostState.Stopped
      }
    }

    override fun webviewHtml(viewId: String, title: String, html: String) {
      val opensToolWindow = opensToolWindow
      val isSelected = selectsNextPage
      selectsNextPage = false
      onEdt { showPage(WebviewId(extensionId, viewId), Page(title, html), opensToolWindow, isSelected) }
    }

    override fun webviewShow(viewId: String): Unit = onEdt { webviewContainer?.selectWebview(WebviewId(extensionId, viewId)) }

    override fun webviewDispose(viewId: String): Unit = onEdt {
      waitingPages.remove(WebviewId(extensionId, viewId))
      webviewContainer?.closeWebview(WebviewId(extensionId, viewId))
    }

    override fun webviewPostMessage(viewId: String, messageJson: String): Unit =
      onEdt { webviewContainer?.postMessage(WebviewId(extensionId, viewId), messageJson) }
  }

  companion object {
    fun getInstance(project: Project): VsCodeHostService = project.service()

    /**
     * Stops the extension in all windows and waits for the end of its processes, so its files can change.
     * Returns the windows in which it ran.
     */
    @RequiresBackgroundThread
    fun stopInAllWindows(extensionId: String): List<VsCodeHostService> =
      ProjectManager.getInstance().openProjects
        .mapNotNull { it.serviceIfCreated<VsCodeHostService>() }
        .filter { it.hosts[extensionId]?.stop(waitsForExit = true) == true }

    /**
     * Starts the installed extension in all open projects, and again in the windows where it ran.
     * After an update, it stays stopped where the user stopped it. After a new installation, it starts there too.
     */
    @RequiresBackgroundThread
    fun startAfterInstallation(extension: InstalledVsCodeExtension, isUpdate: Boolean, windowsWhereItRan: List<VsCodeHostService>) {
      val openWindows = ProjectManager.getInstance().openProjects.filter(::startsExtensions).map(::getInstance)
      for (service in (openWindows + windowsWhereItRan).distinct()) {
        if (!isUpdate) StoppedExtensions.getInstance(service.project).setStopped(extension.id, false)
        service.startWithProject(extension)
      }
    }
  }
}
