package dev.cobalt.vscode.host

import com.google.gson.JsonElement
import com.google.gson.JsonPrimitive
import com.intellij.execution.ExecutionException
import com.intellij.ide.ui.LafManagerListener
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.components.serviceIfCreated
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.progress.runBlockingMaybeCancellable
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.util.NlsSafe
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.impl.local.LocalFileSystemImpl
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import com.intellij.util.concurrency.annotations.RequiresEdt
import dev.cobalt.ai.account.AccountEnvironment
import dev.cobalt.ai.account.AiProvider
import dev.cobalt.ai.account.WindowAccountListener
import dev.cobalt.vscode.CobaltVsCodeBundle
import dev.cobalt.vscode.exthost.ContributedView
import dev.cobalt.vscode.exthost.ExtensionCommand
import dev.cobalt.vscode.exthost.ExtensionData
import dev.cobalt.vscode.exthost.ExtensionDescription
import dev.cobalt.vscode.exthost.ExtensionHostException
import dev.cobalt.vscode.exthost.ExtensionHostSession
import dev.cobalt.vscode.exthost.HostWindow
import dev.cobalt.vscode.exthost.SessionListener
import dev.cobalt.vscode.store.InstalledVsCodeExtension
import dev.cobalt.vscode.ui.WebviewPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import javax.swing.SwingUtilities
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

internal const val SIDE_BAR_ID = "Secondary Side Bar"
private const val MAX_KEPT_LOG_LINES = 1_000
private const val REFRESH_INTERVAL_SECONDS = 2
private const val STOP_TIMEOUT_MS = 10_000L
private val LOG = logger<VsCodeHostService>()

/** Other extensions can start Claude Code too, so they get the Claude account. */
internal fun accountProvider(extensionId: String): AiProvider =
  if (extensionId.equals("google.google-antigravity", ignoreCase = true)) AiProvider.ANTIGRAVITY else AiProvider.CLAUDE

/** One tab of the side bar. Two extensions can use the same view ID. */
internal data class SideBarTab(val extensionId: String, val view: ContributedView, val title: @NlsSafe String)

/** The panel of the side bar. It exists after the user opened the side bar for the first time. */
internal interface SideBar {
  fun update()
  fun select(extensionId: String, viewId: String, takesFocus: Boolean)
  fun closePage(extensionId: String)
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
 * Connects the tool window that manages the extensions with the side bar that shows their views. Use the listeners and the state only on the EDT.
 */
@Service(Service.Level.PROJECT)
internal class VsCodeHostService(private val project: Project, private val scope: CoroutineScope) : Disposable {
  private val hosts = ConcurrentHashMap<String, ExtensionHost>()
  private val keptLog = ArrayDeque<String>()
  private var isDisposed = false

  /** Gets the log lines that came before it, so the user sees why an extension did not start with the project. */
  var hostListener: HostListener? = null
    set(value) {
      field = value
      if (value != null) keptLog.forEach(value::logged)
    }

  var sideBar: SideBar? = null

  init {
    val connection = ApplicationManager.getApplication().messageBus.connect(this)
    connection.subscribe(WindowAccountListener.TOPIC, WindowAccountListener { changedProject, provider, isDifferent ->
      if (changedProject == project && isDifferent) restartWithNewAccount(provider)
    })
    connection.subscribe(LafManagerListener.TOPIC, LafManagerListener { hosts.values.forEach { it.session?.themeChanged() } })
    scope.launch { showChangedFiles() }
  }

  /**
   * The IDE looks for files that another program changed only when it is idle or gets the focus.
   * The programs of an extension change files while the user works in the window. The file watcher knows these files, so a refresh is cheap.
   */
  private suspend fun showChangedFiles() {
    while (true) {
      delay(REFRESH_INTERVAL_SECONDS.seconds)
      if (hosts.values.none { it.session != null }) continue
      val watcher = (LocalFileSystem.getInstance() as? LocalFileSystemImpl)?.fileWatcher ?: return
      if (watcher.isOperational) project.guessProjectDir()?.refresh(true, true)
    }
  }

  private fun restartWithNewAccount(provider: AiProvider) {
    hosts.values.filter { accountProvider(it.extensionId) == provider }.forEach(ExtensionHost::restart)
  }

  fun state(extensionId: String): HostState = hosts[extensionId]?.state ?: HostState.Stopped

  fun start(extension: InstalledVsCodeExtension) {
    StoppedExtensions.getInstance(project).setStopped(extension.id, false)
    host(extension.id)?.start(extension, opensSideBar = true)
  }

  /** Does nothing for an extension that the user stopped or already started. The side bar stays closed. */
  fun startWithProject(extension: InstalledVsCodeExtension) {
    host(extension.id)?.startWithProject(extension)
  }

  /** The extension also stays stopped when the project opens again. */
  fun stop(extensionId: String) {
    StoppedExtensions.getInstance(project).setStopped(extensionId, true)
    hosts[extensionId]?.stop()
  }

  /** The user can start an extension again from its tab. */
  fun restart(extensionId: String) {
    hosts[extensionId]?.restart()
  }

  @Synchronized
  private fun host(extensionId: String): ExtensionHost? =
    if (isDisposed) null else hosts.computeIfAbsent(extensionId, ::ExtensionHost)

  /** The views of all extensions that run. As in VS Code, the extensions that are made for this side bar come first. */
  fun tabs(): List<SideBarTab> = hosts.values.mapNotNull { host -> host.description?.let { host to it } }
    .sortedWith(compareBy({ (_, description) -> !description.hasSecondarySideBar }, { (_, description) -> description.displayName.lowercase() }))
    .flatMap { (host, description) ->
      val views = description.sideBarViews.filter { view -> view.isAvailable { host.session?.contextKeys?.get(it) } }
      views.map { view -> SideBarTab(host.extensionId, view, if (views.count { it.containerId == view.containerId } == 1) view.containerTitle else view.name) }
    }

  /** Returns `null` while the extension does not run. */
  @RequiresEdt
  fun viewPage(tab: SideBarTab): WebviewPage? = hosts[tab.extensionId]?.session?.viewPage(tab.view)

  @RequiresEdt
  fun setViewVisible(tab: SideBarTab, isVisible: Boolean) {
    hosts[tab.extensionId]?.session?.setViewVisible(tab.view.id, isVisible)
  }

  fun description(extensionId: String): ExtensionDescription? = hosts[extensionId]?.description

  /** Reads a value for a `when` clause of a menu in the title of the [tab]. */
  fun context(tab: SideBarTab, key: String): JsonElement? =
    if (key == "view") JsonPrimitive(tab.view.id) else hosts[tab.extensionId]?.session?.contextKeys?.get(key)

  fun runCommand(extensionId: String, command: ExtensionCommand) {
    val session = hosts[extensionId]?.session ?: return
    scope.launch {
      try {
        session.runCommand(command.id)
      }
      catch (e: ExtensionHostException) {
        val text = CobaltVsCodeBundle.message("vscode.command.failed", command.title, StringUtil.escapeXmlEntities(e.message.orEmpty()))
        NotificationGroupManager.getInstance().getNotificationGroup("Cobalt VS Code Host").createNotification(text, NotificationType.ERROR).notify(project)
      }
    }
  }

  private fun showView(extensionId: String, viewId: String, takesFocus: Boolean) {
    val toolWindow = toolWindow() ?: return
    // The content manager creates the side bar when the user did not open it yet.
    toolWindow.contentManager
    sideBar?.select(extensionId, viewId, takesFocus)
    if (takesFocus) toolWindow.activate(null) else toolWindow.show()
  }

  private fun toolWindow() = ToolWindowManager.getInstance(project).getToolWindow(SIDE_BAR_ID)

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
  }

  /** Runs one extension. The lock keeps a start and a stop in the order of the calls. */
  private inner class ExtensionHost(val extensionId: String) : SessionListener, HostWindow {
    var state: HostState = HostState.Stopped
      private set(value) {
        field = value
        hostListener?.stateChanged(extensionId, value)
        sideBar?.update()
      }

    /** Set from the start to the stop, also after a failed start, so the tab can show the error. */
    @Volatile
    var description: ExtensionDescription? = null
      private set
    @Volatile
    var session: ExtensionHostSession? = null
      private set

    private var startedExtension: InstalledVsCodeExtension? = null
    private var job: Job? = null
    /** The first view comes to the front only when the user starts the extension. */
    @Volatile
    private var opensSideBar = false

    @Synchronized
    fun start(extension: InstalledVsCodeExtension, opensSideBar: Boolean) {
      startedExtension = extension
      this.opensSideBar = opensSideBar
      val previousJob = job
      previousJob?.cancel()
      job = scope.launch {
        previousJob?.join()
        run(extension)
      }
    }

    private suspend fun run(extension: InstalledVsCodeExtension) {
      onEdt { state = HostState.Starting }
      try {
        val newDescription = withContext(Dispatchers.IO) { ExtensionDescription.read(extension.rootDir) }
        if (newDescription == null || !newDescription.hasCode) throw ExtensionHostException(CobaltVsCodeBundle.message("vscode.error.no.code"))
        onEdt {
          description = newDescription
          openFirstView()
        }
        val hostHome = HostRuntime.getInstance().home(project)
        val environment = withContext(Dispatchers.IO) { AccountEnvironment.forWindow(project, accountProvider(extension.id)) }
        val dataFolder = ExtensionData.Folder(Path.of(System.getProperty("user.home"), ".cobalt", "vscode-storage"), project.basePath ?: extension.rootDir.toString())
        val newSession = ExtensionHostSession(project, hostHome, newDescription, dataFolder, environment, this, this)
        session = newSession
        newSession.run()
        ended()
      }
      catch (e: TimeoutCancellationException) {
        LOG.warn("The extension host of ${extension.id} did not connect in time", e)
        activationFailed(CobaltVsCodeBundle.message("vscode.error.no.connection"))
      }
      catch (e: CancellationException) {
        // The caller already set the state: the user stopped the extension, or it starts again and keeps its tab.
        throw e
      }
      catch (e: IOException) {
        LOG.warn("The extension host of ${extension.id} failed", e)
        activationFailed(e.message ?: e.javaClass.simpleName)
      }
      catch (e: ExecutionException) {
        activationFailed(e.message ?: e.javaClass.simpleName)
      }
      catch (e: ExtensionHostException) {
        activationFailed(e.message.orEmpty())
      }
      finally {
        session = null
        onEdt { sideBar?.closePage(extensionId) }
      }
    }

    private fun ended() {
      onEdt {
        if (state is HostState.Failed) return@onEdt
        description = null
        state = HostState.Stopped
      }
    }

    private fun openFirstView() {
      sideBar?.update()
      if (!opensSideBar) return
      opensSideBar = false
      tabs().find { it.extensionId == extensionId }?.let { showView(extensionId, it.view.id, takesFocus = true) }
    }

    @Synchronized
    fun startWithProject(extension: InstalledVsCodeExtension) {
      if (startedExtension == null && StoppedExtensions.getInstance(project).startsWithProject(extension)) start(extension, opensSideBar = false)
    }

    @Synchronized
    fun restart() {
      startedExtension?.let { start(it, opensSideBar = false) }
    }

    /** Returns `true` if the user started the extension or it started with the project. */
    fun stop(): Boolean {
      val isStarted = synchronized(this) {
        job?.cancel()
        val isStarted = startedExtension != null
        startedExtension = null
        isStarted
      }
      onEdt {
        description = null
        state = HostState.Stopped
      }
      return isStarted
    }

    suspend fun waitForExit() {
      if (withTimeoutOrNull(STOP_TIMEOUT_MS.milliseconds) { job?.join() } == null) LOG.warn("The extension host of $extensionId did not stop in time")
    }

    override fun log(line: String) {
      val name = description?.displayName ?: extensionId
      onEdt { keepLog("[$name] $line") }
    }

    override fun started(milliseconds: Long) = onEdt {
      if (state == HostState.Starting) state = HostState.Active(milliseconds)
    }

    override fun activationFailed(reason: String) {
      onEdt { state = HostState.Failed(reason) }
      synchronized(this) { if (session != null) job?.cancel() }
    }

    /** The tabs and the buttons of the side bar depend on these values. */
    override fun contextChanged() = onEdt { sideBar?.update() }

    override fun showView(viewId: String, takesFocus: Boolean) = onEdt { showView(extensionId, viewId, takesFocus) }
    override fun showSideBar() = onEdt { toolWindow()?.activate(null) }
    override fun hideSideBar() = onEdt { toolWindow()?.hide() }
    override fun toggleSideBar() = onEdt { toolWindow()?.let { if (it.isVisible) it.hide() else it.activate(null) } }
    override fun maximizeSideBar() = onEdt { toolWindow()?.let { ToolWindowManager.getInstance(project).setMaximized(it, true) } }
    override fun restartExtension() = restart()
  }

  companion object {
    fun getInstance(project: Project): VsCodeHostService = project.service()

    /**
     * Stops the extension in all windows and waits for the end of its processes, so its files can change.
     * Returns the windows in which it ran.
     */
    @RequiresBackgroundThread
    fun stopInAllWindows(extensionId: String): List<VsCodeHostService> {
      val services = ProjectManager.getInstance().openProjects.mapNotNull { it.serviceIfCreated<VsCodeHostService>() }
        .filter { it.hosts[extensionId]?.stop() == true }
      runBlockingMaybeCancellable { services.forEach { it.hosts[extensionId]?.waitForExit() } }
      return services
    }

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
