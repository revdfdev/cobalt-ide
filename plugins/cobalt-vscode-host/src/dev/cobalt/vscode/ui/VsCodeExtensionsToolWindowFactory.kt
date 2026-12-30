package dev.cobalt.vscode.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.JBMenuItem
import com.intellij.openapi.ui.JBPopupMenu
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.NlsContexts
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.JBSplitter
import com.intellij.ui.SearchTextField
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.ui.content.ContentFactory
import com.intellij.util.ui.JBUI
import dev.cobalt.vscode.CobaltVsCodeBundle
import dev.cobalt.vscode.host.HostListener
import dev.cobalt.vscode.host.HostState
import dev.cobalt.vscode.host.VsCodeHostService
import dev.cobalt.vscode.openvsx.OpenVsxClient
import dev.cobalt.vscode.openvsx.OpenVsxExtension
import dev.cobalt.vscode.store.InstalledVsCodeExtension
import dev.cobalt.vscode.store.VsCodeExtensionStore
import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.Point
import java.awt.Rectangle
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.JButton
import javax.swing.JProgressBar
import javax.swing.Scrollable
import javax.swing.SwingUtilities
import javax.swing.Timer
import javax.swing.event.DocumentEvent

class VsCodeExtensionsToolWindowFactory : ToolWindowFactory, DumbAware {
  override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
    val panel = VsCodeExtensionsPanel(project)
    val content = ContentFactory.getInstance().createContent(panel, "", false)
    Disposer.register(content, panel)
    toolWindow.contentManager.addContent(content)
    toolWindow.setTitleActions(listOf(InstallFromVsixAction(panel)))
  }
}

private const val MAX_LOG_CHARS = 100_000
private const val PROGRESS_REFRESH_MS = 100

private class InstallFromVsixAction(private val panel: VsCodeExtensionsPanel)
  : DumbAwareAction(CobaltVsCodeBundle.message("vscode.action.install.vsix"), null, AllIcons.General.Add) {
  override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT

  override fun actionPerformed(e: AnActionEvent) = panel.installLocalVsix()
}

private class VsCodeExtensionsPanel(private val project: Project) : JBPanel<VsCodeExtensionsPanel>(BorderLayout()), HostListener, Disposable {
  private val service = VsCodeHostService.getInstance(project)
  private val searchField = SearchTextField(false)
  private val icons = ExtensionIcons(::repaintRows)
  private val renderer = ExtensionListCellRenderer(icons, ::rowState)
  private val installedSection = section("vscode.section.installed", "vscode.empty.installed")
  private val resultSection = section("vscode.section.results", "vscode.empty.results").apply { isVisible = false }
  private val logArea = JBTextArea(6, 30).apply { isEditable = false; lineWrap = true }
  private val logScrollPane = JBScrollPane(logArea).apply { isVisible = false }
  /** An error can need more than one line. */
  private val statusText = JBTextArea().apply {
    isEditable = false
    isFocusable = false
    isOpaque = false
    lineWrap = true
    wrapStyleWord = true
    font = JBUI.Fonts.label()
    border = JBUI.Borders.empty()
  }
  private val installProgress = InstallProgressPanel(::repaintRows)
  /** The keys are extension IDs in lowercase, because the case can differ between Open VSX and the package. */
  private var installedVersions = emptyMap<String, String>()
  private var searchNumber = 0

  init {
    service.hostListener = this
    searchField.textEditor.emptyText.text = CobaltVsCodeBundle.message("vscode.search.placeholder")
    searchField.textEditor.addActionListener { runSearch() }
    searchField.addDocumentListener(object : DocumentAdapter() {
      override fun textChanged(e: DocumentEvent) {
        if (searchField.text.isBlank()) runSearch()
      }
    })

    val sections = SectionsPanel().apply {
      add(resultSection)
      add(installedSection)
    }
    val split = JBSplitter(true, 0.78f).apply {
      firstComponent = JBScrollPane(sections).apply { border = JBUI.Borders.empty() }
      secondComponent = logScrollPane
    }
    add(JBPanel<JBPanel<*>>(BorderLayout()).apply {
      border = JBUI.Borders.empty(6, 8)
      add(searchField, BorderLayout.CENTER)
    }, BorderLayout.NORTH)
    add(split, BorderLayout.CENTER)
    add(JBPanel<JBPanel<*>>(BorderLayout()).apply {
      border = JBUI.Borders.empty(4, 8)
      add(installProgress, BorderLayout.NORTH)
      add(statusText, BorderLayout.SOUTH)
    }, BorderLayout.SOUTH)

    showStatus(CobaltVsCodeBundle.message("vscode.status.idle"))
    refreshInstalled()
  }

  override fun logged(line: String) {
    if (!logScrollPane.isVisible) {
      logScrollPane.isVisible = true
      revalidate()
    }
    logArea.append("$line\n")
    val extraChars = logArea.document.length - MAX_LOG_CHARS
    if (extraChars > 0) logArea.document.remove(0, extraChars)
    logArea.caretPosition = logArea.document.length
  }

  override fun stateChanged(extensionId: String, state: HostState) {
    when (state) {
      is HostState.Failed -> showStatus(CobaltVsCodeBundle.message("vscode.status.failed", extensionId, state.reason))
      is HostState.Active -> showStatus(CobaltVsCodeBundle.message("vscode.status.activated", extensionId))
      HostState.Starting -> showStatus(CobaltVsCodeBundle.message("vscode.status.starting", extensionId))
      HostState.Stopped -> showStatus(CobaltVsCodeBundle.message("vscode.status.stopped", extensionId))
    }
    repaintRows()
  }

  fun installLocalVsix() {
    val descriptor = FileChooserDescriptorFactory.createSingleFileDescriptor("vsix").withTitle(CobaltVsCodeBundle.message("vscode.chooser.vsix.title"))
    val file = FileChooser.chooseFile(descriptor, project, null)?.toNioPath() ?: return
    install(id = null, file.fileName.toString()) { indicator -> unpack(file, file.fileName.toString(), indicator) }
  }

  private fun section(titleKey: String, emptyKey: String) = ExtensionListSection(
    title = CobaltVsCodeBundle.message(titleKey),
    emptyText = CobaltVsCodeBundle.message(emptyKey),
    renderer = renderer,
    runMainAction = ::runMainAction,
    runRowAction = ::runRowAction,
    createMenu = ::createMenu,
  )

  private fun rowState(item: ExtensionItem): RowState {
    if (item.id == installProgress.extensionId) return RowState(badge = installProgress.shortText, actionText = null, actionIcon = null)
    return when (item) {
      is ExtensionItem.Installed -> RowState(hostBadge(item.id), actionText = null, actionIcon = AllIcons.General.GearPlain)
      is ExtensionItem.Available -> when (installedVersions[item.id.lowercase()]) {
        null -> RowState(badge = null, CobaltVsCodeBundle.message("vscode.action.install"), actionIcon = null)
        item.extension.version -> RowState(CobaltVsCodeBundle.message("vscode.badge.installed"), actionText = null, actionIcon = null)
        else -> RowState(badge = null, CobaltVsCodeBundle.message("vscode.action.update"), actionIcon = null)
      }
    }
  }

  private fun hostBadge(id: String): String? = when (val state = service.state(id)) {
    HostState.Starting -> CobaltVsCodeBundle.message("vscode.badge.starting")
    is HostState.Active -> CobaltVsCodeBundle.message("vscode.badge.activation", state.activationMilliseconds)
    is HostState.Failed -> CobaltVsCodeBundle.message("vscode.badge.failed")
    HostState.Stopped -> null
  }

  private fun isRunning(id: String): Boolean = when (service.state(id)) {
    HostState.Starting, is HostState.Active -> true
    is HostState.Failed, HostState.Stopped -> false
  }

  private fun runMainAction(item: ExtensionItem) {
    when (item) {
      is ExtensionItem.Installed -> if (!isRunning(item.id)) start(item.extension)
      is ExtensionItem.Available -> if (installedVersions[item.id.lowercase()] != item.extension.version) installFromOpenVsx(item.extension)
    }
  }

  private fun runRowAction(item: ExtensionItem, point: Point, list: JBList<ExtensionItem>) {
    when (item) {
      is ExtensionItem.Installed -> createMenu(item).show(list, point.x, point.y)
      is ExtensionItem.Available -> runMainAction(item)
    }
  }

  private fun createMenu(item: ExtensionItem) = JBPopupMenu().apply {
    fun action(key: String, isEnabled: Boolean = true, run: () -> Unit) {
      add(JBMenuItem(CobaltVsCodeBundle.message(key)).apply {
        this.isEnabled = isEnabled
        addActionListener { run() }
      })
    }
    when (item) {
      is ExtensionItem.Installed -> {
        if (isRunning(item.id)) action("vscode.action.stop") { inBackground { service.stop(item.id) } }
        else action("vscode.action.start") { start(item.extension) }
        action("vscode.action.uninstall") { uninstall(item.extension) }
      }
      is ExtensionItem.Available -> {
        val installedVersion = installedVersions[item.id.lowercase()]
        val key = if (installedVersion == null) "vscode.action.install" else "vscode.action.update"
        action(key, isEnabled = installedVersion != item.extension.version) { installFromOpenVsx(item.extension) }
      }
    }
  }

  private fun refreshInstalled() {
    inBackground {
      val extensions = VsCodeExtensionStore.listInstalled()
      SwingUtilities.invokeLater {
        installedVersions = extensions.associate { it.id.lowercase() to it.version }
        installedSection.setItems(extensions.map(ExtensionItem::Installed))
        repaintRows()
      }
    }
  }

  private fun runSearch() {
    val query = searchField.text.trim()
    // A slow answer to an older search must not replace a newer one.
    val number = ++searchNumber
    if (query.isEmpty()) {
      resultSection.isVisible = false
      showStatus(CobaltVsCodeBundle.message("vscode.status.idle"))
      return
    }
    showStatus(CobaltVsCodeBundle.message("vscode.status.searching"))
    inBackground {
      val found = OpenVsxClient.search(query)
      SwingUtilities.invokeLater {
        if (number != searchNumber) return@invokeLater
        resultSection.setItems(found.map(ExtensionItem::Available))
        resultSection.isVisible = true
        showStatus(CobaltVsCodeBundle.message("vscode.status.found", found.size))
      }
    }
  }

  private fun installFromOpenVsx(extension: OpenVsxExtension) {
    install(extension.id, extension.displayName) { indicator ->
      indicator.text = CobaltVsCodeBundle.message("vscode.progress.downloading", extension.displayName)
      val file = OpenVsxClient.downloadVsix(extension, indicator)
      try {
        unpack(file, extension.displayName, indicator)
      }
      finally {
        Files.deleteIfExists(file)
      }
    }
  }

  private fun unpack(file: Path, name: String, indicator: ProgressIndicator): InstalledVsCodeExtension {
    indicator.isIndeterminate = false
    indicator.fraction = 0.0
    indicator.text = CobaltVsCodeBundle.message("vscode.progress.installing", name)
    indicator.text2 = ""
    var windows = emptyList<VsCodeHostService>()
    var isUpdate = false
    val installed = VsCodeExtensionStore.installVsix(file, indicator) { id ->
      isUpdate = VsCodeExtensionStore.listInstalled().any { it.id == id }
      windows = VsCodeHostService.stopInAllWindows(id)
    }
    VsCodeHostService.startAfterInstallation(installed, isUpdate, windows)
    return installed
  }

  private fun install(id: String?, name: String, run: (ProgressIndicator) -> InstalledVsCodeExtension) {
    if (installProgress.isVisible) {
      showStatus(CobaltVsCodeBundle.message("vscode.status.install.busy"))
      return
    }
    installProgress.start(id)
    ProgressManager.getInstance().run(object : Task.Backgroundable(project, CobaltVsCodeBundle.message("vscode.progress.title", name), true) {
      private lateinit var installed: InstalledVsCodeExtension

      override fun run(indicator: ProgressIndicator) {
        installProgress.indicator = indicator
        installed = run(indicator)
      }

      override fun onSuccess() = showStatus(CobaltVsCodeBundle.message("vscode.status.installed", installed.displayName, installed.version))

      override fun onCancel() = showStatus(CobaltVsCodeBundle.message("vscode.status.install.canceled", name))

      override fun onThrowable(error: Throwable) = showError(error)

      override fun onFinished() {
        installProgress.stop()
        refreshInstalled()
      }
    })
  }

  private fun start(extension: InstalledVsCodeExtension) = inBackground { service.start(extension) }

  private fun uninstall(extension: InstalledVsCodeExtension) {
    inBackground {
      VsCodeHostService.stopInAllWindows(extension.id)
      VsCodeExtensionStore.uninstall(extension)
      SwingUtilities.invokeLater {
        showStatus(CobaltVsCodeBundle.message("vscode.status.uninstalled", extension.displayName))
        refreshInstalled()
      }
    }
  }

  private fun inBackground(action: () -> Unit) {
    ApplicationManager.getApplication().executeOnPooledThread {
      try {
        action()
      }
      catch (e: ProcessCanceledException) {
        throw e
      }
      catch (e: Exception) {
        SwingUtilities.invokeLater { showError(e) }
      }
    }
  }

  private fun showError(error: Throwable) =
    showStatus(CobaltVsCodeBundle.message("vscode.status.error", error.message ?: error.javaClass.simpleName))

  private fun showStatus(@NlsContexts.Label text: String) {
    statusText.text = text
    statusText.accessibleContext.accessibleDescription = text
  }

  private fun repaintRows() {
    installedSection.repaintRows()
    resultSection.repaintRows()
  }

  override fun dispose() {
    installProgress.stop()
    service.hostListener = null
  }
}

/** Shows the progress of one installation. The task in the status bar uses the same [indicator]. */
private class InstallProgressPanel(private val onUpdate: () -> Unit) : JBPanel<InstallProgressPanel>(BorderLayout(JBUI.scale(6), JBUI.scale(2))) {
  @Volatile
  var indicator: ProgressIndicator? = null
  var extensionId: String? = null
    private set
  var shortText: String? = null
    private set

  private val label = JBLabel().apply { putClientProperty("html.disable", true) }
  private val bar = JProgressBar(0, 100)
  private val timer = Timer(PROGRESS_REFRESH_MS) { refresh() }

  init {
    isVisible = false
    add(label, BorderLayout.NORTH)
    add(bar, BorderLayout.CENTER)
    add(JButton(CobaltVsCodeBundle.message("vscode.action.cancel")).apply { addActionListener { indicator?.cancel() } }, BorderLayout.EAST)
  }

  fun start(extensionId: String?) {
    this.extensionId = extensionId
    refresh()
    isVisible = true
    timer.start()
  }

  fun stop() {
    timer.stop()
    indicator = null
    extensionId = null
    shortText = null
    isVisible = false
  }

  private fun refresh() {
    val current = indicator
    val percent = if (current == null || current.isIndeterminate) null else (current.fraction * 100).toInt().coerceIn(0, 100)
    bar.isIndeterminate = percent == null
    bar.value = percent ?: 0
    val text = current?.text.orEmpty()
    val details = current?.text2.orEmpty()
    label.text = when {
      percent == null -> text.ifEmpty { " " }
      details.isEmpty() -> CobaltVsCodeBundle.message("vscode.progress.percent", text, percent)
      else -> CobaltVsCodeBundle.message("vscode.progress.percent.details", text, percent, details)
    }
    shortText = percent?.let { "$it%" }
    onUpdate()
  }
}

/** Follows the width of the scroll pane, so that a long description is cut and not scrolled. */
private class SectionsPanel : JBPanel<SectionsPanel>(VerticalLayout(0)), Scrollable {
  override fun getPreferredScrollableViewportSize(): Dimension = preferredSize
  override fun getScrollableUnitIncrement(visibleRect: Rectangle, orientation: Int, direction: Int): Int = JBUI.scale(20)
  override fun getScrollableBlockIncrement(visibleRect: Rectangle, orientation: Int, direction: Int): Int = visibleRect.height
  override fun getScrollableTracksViewportWidth(): Boolean = true
  override fun getScrollableTracksViewportHeight(): Boolean = false
}
