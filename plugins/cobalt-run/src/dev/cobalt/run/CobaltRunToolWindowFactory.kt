package dev.cobalt.run

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.service
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootEvent
import com.intellij.openapi.roots.ModuleRootListener
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.content.ContentFactory
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.HyperlinkEventAction
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.concurrency.annotations.RequiresEdt
import com.intellij.util.ui.JBUI
import dev.cobalt.run.launch.LAUNCH_JSON_PATH
import dev.cobalt.run.launch.LaunchConfiguration
import dev.cobalt.run.launch.LaunchFile
import dev.cobalt.run.launch.LaunchJson
import dev.cobalt.run.launch.LaunchStarter
import dev.cobalt.run.launch.LaunchTemplates
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.io.IOException
import java.nio.file.Path
import javax.swing.BoxLayout
import javax.swing.DefaultComboBoxModel
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.JList
import javax.swing.JPanel

class CobaltRunToolWindowFactory : ToolWindowFactory, DumbAware {
  override fun init(toolWindow: ToolWindow) {
    toolWindow.stripeTitle = CobaltRunBundle.message("run.debug.title")
  }

  override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
    val view = RunAndDebugView(project)
    val content = ContentFactory.getInstance().createContent(view, "", false).apply {
      isCloseable = false
      setDisposer(view)
    }
    toolWindow.contentManager.addContent(content)
    view.start()
  }
}

/**
 * The Run and Debug view of the side bar, as in VS Code.
 * With a `launch.json`, the top bar lists its configurations, with Start Debugging, Run Without Debugging and a button that opens the file.
 * With no `launch.json`, the view shows how to start: open a file, the Run and Debug button, and a link that creates `launch.json`.
 * The automatic configurations are the targets that Cobalt finds in the workspace folders.
 */
private class RunAndDebugView(private val project: Project) : JPanel(BorderLayout()), Disposable {
  private lateinit var runAndDebugButton: JButton
  private val configurationModel = DefaultComboBoxModel<LaunchConfiguration>()
  private val configurationBox = ComboBox(configurationModel).apply { renderer = LaunchRenderer { multipleFolders } }
  private val launchBar = JPanel(FlowLayout(FlowLayout.LEFT, 4, 0))
  private val errorPanel = JPanel().apply { layout = BoxLayout(this, BoxLayout.Y_AXIS) }
  private val welcome: JPanel
  private val breakpoints = BreakpointsSection(project)
  private var launchFiles: List<LaunchFile> = emptyList()
  private var multipleFolders = false
  private var search: Deferred<List<RunTarget>>? = null
  private var launchRead: Job? = null

  init {
    launchBar.add(iconButton(AllIcons.Actions.StartDebugger, "run.debug.start.debugging") { startSelected(debug = true) })
    launchBar.add(configurationBox)
    launchBar.add(iconButton(AllIcons.Actions.Execute, "run.debug.run.without.debugging") { startSelected(debug = false) })
    launchBar.add(iconButton(AllIcons.General.Settings, "run.debug.open.launch.json") { openSelectedLaunchJson() })

    welcome = panel {
      row {
        text(CobaltRunBundle.message("run.debug.open.file"), action = link { openFile() }).align(AlignX.FILL)
      }
      row {
        runAndDebugButton = button(CobaltRunBundle.message("run.debug.button")) { runAndDebugCurrentFile() }
          .align(AlignX.FILL).component
      }
      row {
        text(CobaltRunBundle.message("run.debug.create.launch.json"), action = link { createLaunchJson() }).align(AlignX.FILL)
      }
      row {
        text(CobaltRunBundle.message("run.debug.show.automatic"), action = link { showAutomaticConfigurations() }).align(AlignX.FILL)
      }
    }.apply { border = JBUI.Borders.empty(8, 12) }

    val top = JPanel(BorderLayout()).apply {
      border = JBUI.Borders.empty(6, 8)
      add(launchBar, BorderLayout.NORTH)
      add(errorPanel, BorderLayout.CENTER)
    }
    add(top, BorderLayout.NORTH)
    add(JBScrollPane(welcome).apply { border = JBUI.Borders.empty() }, BorderLayout.CENTER)
    add(JBScrollPane(breakpoints).apply { border = JBUI.Borders.customLineTop(JBUI.CurrentTheme.ToolWindow.borderColor()) }, BorderLayout.SOUTH)
    Disposer.register(this, breakpoints)
    showLaunchFiles(emptyList())
  }

  /** Starts the first reads and follows the changes of the workspace folders and of `launch.json`. Call it after the view has its disposer. */
  @RequiresEdt
  fun start() {
    val connection = project.messageBus.connect(this)
    connection.subscribe(ModuleRootListener.TOPIC, object : ModuleRootListener {
      override fun rootsChanged(event: ModuleRootEvent) {
        ApplicationManager.getApplication().invokeLater({ refresh() }, ModalityState.any(), project.disposed)
      }
    })
    connection.subscribe(VirtualFileManager.VFS_CHANGES, object : BulkFileListener {
      override fun after(events: List<VFileEvent>) {
        if (events.any { it.path.endsWith("/$LAUNCH_JSON_PATH") || it.path.endsWith("/.vscode") }) {
          ApplicationManager.getApplication().invokeLater({ readLaunchFiles() }, ModalityState.any(), project.disposed)
        }
      }
    })
    refresh()
    breakpoints.start()
  }

  override fun dispose() {
    search?.cancel()
    launchRead?.cancel()
  }

  /** The search reads the disk, so it runs off the EDT. A new search cancels the search before it. */
  @RequiresEdt
  private fun refresh() {
    search?.cancel()
    search = project.service<CobaltRunScope>().scope.async {
      val roots = readAction { CobaltProjectDetector.workspaceDirs(project) }
      withContext(Dispatchers.IO) { CobaltProjectDetector.findTargets(roots) }
    }
    readLaunchFiles()
  }

  @RequiresEdt
  private fun readLaunchFiles() {
    launchRead?.cancel()
    launchRead = project.service<CobaltRunScope>().scope.launch {
      val folders = readAction { CobaltWorkspaceFolders.topLevel(project) }
      val files = withContext(Dispatchers.IO) { LaunchJson.read(folders) }
      withContext(Dispatchers.EDT) { showLaunchFiles(files) }
    }
  }

  @RequiresEdt
  private fun showLaunchFiles(files: List<LaunchFile>) {
    launchFiles = files
    multipleFolders = files.map { it.folder }.distinct().size > 1
    val previous = configurationBox.selectedItem as? LaunchConfiguration
    configurationModel.removeAllElements()
    val configurations = files.flatMap { it.configurations }
    configurations.forEach(configurationModel::addElement)
    configurations.firstOrNull { it.name == previous?.name && it.folder == previous.folder }?.let { configurationBox.selectedItem = it }

    errorPanel.removeAll()
    for (file in files.filter { it.error != null }) {
      errorPanel.add(panel {
        row { text(file.error.orEmpty()).applyToComponent { foreground = SimpleTextAttributes.ERROR_ATTRIBUTES.fgColor } }
        row { text(CobaltRunBundle.message("run.debug.launch.error.link"), action = link { openLaunchFile(file, file.errorLine, file.errorColumn) }) }
      })
    }
    launchBar.isVisible = files.isNotEmpty()
    welcome.isVisible = files.isEmpty()
    revalidate()
    repaint()
  }

  @RequiresEdt
  private fun startSelected(debug: Boolean) {
    val configuration = configurationBox.selectedItem as? LaunchConfiguration ?: return
    LaunchStarter.start(project, configuration, debug)
  }

  @RequiresEdt
  private fun openSelectedLaunchJson() {
    val selected = configurationBox.selectedItem as? LaunchConfiguration
    val file = launchFiles.firstOrNull { it.folder == selected?.folder } ?: launchFiles.firstOrNull() ?: return
    openLaunchFile(file, 1, 1)
  }

  private fun openLaunchFile(file: LaunchFile, line: Int, column: Int) {
    val virtualFile = LocalFileSystem.getInstance().refreshAndFindFileByPath(file.file) ?: return
    OpenFileDescriptor(project, virtualFile, maxOf(0, line - 1), maxOf(0, column - 1)).navigate(true)
  }

  @RequiresEdt
  private fun openFile() {
    val descriptor = FileChooserDescriptorFactory.createSingleFileDescriptor()
    val file = FileChooser.chooseFile(descriptor, project, firstFolder()) ?: return
    FileEditorManager.getInstance(project).openFile(file, true)
  }

  /**
   * Debugs the file open in the editor, as VS Code's Run and Debug button does.
   * With no file that Cobalt can debug, it lists the automatic configurations.
   */
  @RequiresEdt
  private fun runAndDebugCurrentFile() {
    val file = FileEditorManager.getInstance(project).selectedFiles.firstOrNull()?.takeIf { it.isInLocalFileSystem }
    val folder = file?.let { current -> CobaltWorkspaceFolders.topLevel(project).firstOrNull { current.path.startsWith("$it/") } }
    val launch = if (file != null && folder != null) LaunchTemplates.forFile(file, folder) else null
    if (launch == null) {
      showAutomaticConfigurations()
      return
    }
    LaunchStarter.start(project, launch, debug = true)
  }

  /** Lists the automatic configurations under the Run and Debug button. A choice runs it in the Run tool window. */
  @RequiresEdt
  private fun showAutomaticConfigurations() {
    val pending = search ?: return
    project.service<CobaltRunScope>().scope.launch {
      val targets = pending.await()
      withContext(Dispatchers.EDT) {
        if (!runAndDebugButton.isShowing) return@withContext
        if (targets.isEmpty()) {
          val key = if (firstFolder() == null) "run.debug.no.folders" else "run.debug.nothing.to.run"
          JBPopupFactory.getInstance().createMessage(CobaltRunBundle.message(key)).showUnderneathOf(runAndDebugButton)
          return@withContext
        }
        JBPopupFactory.getInstance().createPopupChooserBuilder(targets)
          .setTitle(CobaltRunBundle.message("run.debug.automatic.title"))
          .setRenderer(TargetRenderer())
          .setNamerForFiltering { "${it.action.label} ${it.displayDirectory}" }
          .setItemChosenCallback { CobaltTargetRun.run(project, it) }
          .createPopup()
          .showUnderneathOf(runAndDebugButton)
      }
    }
  }

  /**
   * Opens `.vscode/launch.json` of the first workspace folder.
   * When the file does not exist, it writes one configuration for each target that Cobalt can debug, in the format of VS Code.
   */
  @RequiresEdt
  private fun createLaunchJson() {
    val folder = firstFolder()
    val pending = search
    if (folder == null || pending == null) {
      Messages.showInfoMessage(project, CobaltRunBundle.message("run.debug.no.folders"), CobaltRunBundle.message("run.debug.title"))
      return
    }
    project.service<CobaltRunScope>().scope.launch {
      val text = LaunchTemplates.launchJson(folder.path, pending.await())
      withContext(Dispatchers.EDT) { writeLaunchJson(folder, text) }
    }
  }

  @RequiresEdt
  private fun writeLaunchJson(folder: VirtualFile, text: String) {
    val file = try {
      WriteAction.compute<VirtualFile, IOException> {
        val vscode = folder.findChild(".vscode") ?: folder.createChildDirectory(this, ".vscode")
        vscode.findChild("launch.json") ?: vscode.createChildData(this, "launch.json").also { VfsUtil.saveText(it, text) }
      }
    }
    catch (e: IOException) {
      Messages.showErrorDialog(project, CobaltRunBundle.message("run.debug.launch.json.failed", e.message ?: e.javaClass.simpleName),
                               CobaltRunBundle.message("run.debug.title"))
      return
    }
    FileEditorManager.getInstance(project).openFile(file, true)
  }

  private fun firstFolder(): VirtualFile? =
    CobaltWorkspaceFolders.topLevel(project).firstOrNull()?.let { LocalFileSystem.getInstance().findFileByNioFile(Path.of(it)) }

  private fun iconButton(icon: Icon, tooltipKey: String, action: () -> Unit): JButton = JButton(icon).apply {
    toolTipText = CobaltRunBundle.message(tooltipKey)
    putClientProperty("JButton.buttonType", "square")
    addActionListener { action() }
  }

  private fun link(action: () -> Unit): HyperlinkEventAction = HyperlinkEventAction { action() }
}

private class LaunchRenderer(private val showFolder: () -> Boolean) : ColoredListCellRenderer<LaunchConfiguration>() {
  override fun customizeCellRenderer(list: JList<out LaunchConfiguration>, value: LaunchConfiguration?, index: Int, selected: Boolean, hasFocus: Boolean) {
    value ?: return
    append(value.name)
    if (showFolder()) append("  (${value.folder.substringAfterLast('/')})", SimpleTextAttributes.GRAYED_ATTRIBUTES)
  }
}

private class TargetRenderer : ColoredListCellRenderer<RunTarget>() {
  override fun customizeCellRenderer(list: JList<out RunTarget>, value: RunTarget?, index: Int, selected: Boolean, hasFocus: Boolean) {
    value ?: return
    icon = LanguageKind.of(value.action)?.icon
    append(value.action.label)
    append("   ${value.displayDirectory}", SimpleTextAttributes.GRAYED_ATTRIBUTES)
    append("   ${value.action.commandLine}", SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES)
  }
}
