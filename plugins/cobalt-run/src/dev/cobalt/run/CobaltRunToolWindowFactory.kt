package dev.cobalt.run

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
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootEvent
import com.intellij.openapi.roots.ModuleRootListener
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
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
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.BorderLayout
import java.io.IOException
import java.nio.file.Path
import javax.swing.JButton
import javax.swing.JList
import javax.swing.JPanel

private const val LAUNCH_JSON_TEMPLATE = """{
  "version": "0.2.0",
  "configurations": []
}
"""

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
 * The Run and Debug view of the side bar, as in VS Code. With no `launch.json`, it shows how to start:
 * open a file, the Run and Debug button, and a link that creates `launch.json`.
 * The automatic configurations are the targets that Cobalt finds in the workspace folders.
 */
private class RunAndDebugView(private val project: Project) : JPanel(BorderLayout()), Disposable {
  private lateinit var runAndDebugButton: JButton
  private var search: Deferred<List<RunTarget>>? = null

  init {
    val welcome = panel {
      row {
        text(CobaltRunBundle.message("run.debug.open.file"), action = link { openFile() }).align(AlignX.FILL)
      }
      row {
        runAndDebugButton = button(CobaltRunBundle.message("run.debug.button")) { showAutomaticConfigurations() }
          .align(AlignX.FILL).component
      }
      row {
        text(CobaltRunBundle.message("run.debug.create.launch.json"), action = link { createLaunchJson() }).align(AlignX.FILL)
      }
      row {
        text(CobaltRunBundle.message("run.debug.show.automatic"), action = link { showAutomaticConfigurations() }).align(AlignX.FILL)
      }
    }.apply { border = JBUI.Borders.empty(8, 12) }
    add(JBScrollPane(welcome).apply { border = JBUI.Borders.empty() }, BorderLayout.CENTER)
  }

  /** Starts the first search and follows the changes of the workspace folders. Call it after the view has its disposer. */
  @RequiresEdt
  fun start() {
    project.messageBus.connect(this).subscribe(ModuleRootListener.TOPIC, object : ModuleRootListener {
      override fun rootsChanged(event: ModuleRootEvent) {
        ApplicationManager.getApplication().invokeLater({ refresh() }, ModalityState.any(), project.disposed)
      }
    })
    refresh()
  }

  override fun dispose() {
    search?.cancel()
  }

  /** The search reads the disk, so it runs off the EDT. A new search cancels the search before it. */
  @RequiresEdt
  private fun refresh() {
    search?.cancel()
    search = project.service<CobaltRunScope>().scope.async {
      val roots = readAction { CobaltProjectDetector.workspaceDirs(project) }
      withContext(Dispatchers.IO) { CobaltProjectDetector.findTargets(roots) }
    }
  }

  @RequiresEdt
  private fun openFile() {
    val descriptor = FileChooserDescriptorFactory.createSingleFileDescriptor()
    val file = FileChooser.chooseFile(descriptor, project, firstFolder()) ?: return
    FileEditorManager.getInstance(project).openFile(file, true)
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

  /** Opens `.vscode/launch.json` of the first workspace folder. When the file does not exist, it writes the empty file of VS Code first. */
  @RequiresEdt
  private fun createLaunchJson() {
    val folder = firstFolder()
    if (folder == null) {
      Messages.showInfoMessage(project, CobaltRunBundle.message("run.debug.no.folders"), CobaltRunBundle.message("run.debug.title"))
      return
    }
    val file = try {
      WriteAction.compute<VirtualFile, IOException> {
        val vscode = folder.findChild(".vscode") ?: folder.createChildDirectory(this, ".vscode")
        vscode.findChild("launch.json") ?: vscode.createChildData(this, "launch.json").also { VfsUtil.saveText(it, LAUNCH_JSON_TEMPLATE) }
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
    CobaltProjectDetector.workspaceDirs(project).firstOrNull()?.let { LocalFileSystem.getInstance().findFileByNioFile(Path.of(it)) }

  private fun link(action: () -> Unit): HyperlinkEventAction = HyperlinkEventAction { action() }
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
