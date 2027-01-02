package dev.cobalt.workspace

import com.intellij.ide.impl.OpenProjectTask
import com.intellij.ide.impl.ProjectUtil
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.platform.ide.CoreUiCoroutineScopeHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/** The scope of the attach work of one project. The platform cancels it when the project closes. */
@Service(Service.Level.PROJECT)
internal class CobaltWorkspaceScope(val coroutineScope: CoroutineScope)

class AddFolderToWorkspaceAction : AnAction() {
  override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

  override fun update(e: AnActionEvent) {
    e.presentation.isEnabledAndVisible = e.project != null
  }

  override fun actionPerformed(e: AnActionEvent) {
    val project = e.project ?: return
    val descriptor = FileChooserDescriptorFactory.createSingleFolderDescriptor().apply {
      title = CobaltWorkspaceBundle.message("workspace.chooser.add.title")
    }
    val chosen = FileChooser.chooseFile(descriptor, project, CobaltWorkspaceManager.lastDir()) ?: return
    val dir = chosen.toNioPath()
    project.service<CobaltWorkspaceScope>().coroutineScope.launch {
      when {
        CobaltWorkspaceManager.isAttached(project, dir) -> CobaltWorkspaceManager.notify(
          project,
          CobaltWorkspaceBundle.message("workspace.already.attached", chosen.name),
          NotificationType.WARNING,
        )
        CobaltWorkspaceManager.attachFolder(project, dir) -> CobaltWorkspaceManager.notify(
          project,
          CobaltWorkspaceBundle.message("workspace.added", chosen.name),
        )
        else -> CobaltWorkspaceManager.notify(
          project,
          CobaltWorkspaceBundle.message("workspace.not.attached", chosen.name),
          NotificationType.WARNING,
        )
      }
    }
  }
}

class SaveWorkspaceAction : AnAction() {
  override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

  override fun update(e: AnActionEvent) {
    e.presentation.isEnabledAndVisible = e.project != null
  }

  override fun actionPerformed(e: AnActionEvent) {
    val project = e.project ?: return
    val descriptor = FileSaverDescriptor(
      CobaltWorkspaceBundle.message("workspace.chooser.save.title"),
      CobaltWorkspaceBundle.message("workspace.chooser.save.description"),
      "cobalt-workspace",
    )
    val baseDir = CobaltWorkspaceManager.lastDir()
    val defaultName = "${project.name}.cobalt-workspace"
    val wrapper = FileChooserFactory.getInstance().createSaveFileDialog(descriptor, project).save(baseDir, defaultName) ?: return
    val file = wrapper.file.toPath()
    val folders = CobaltWorkspaceManager.listFolders(project)
    try {
      Files.writeString(file, CobaltWorkspaceManager.serializeWorkspace(folders), StandardCharsets.UTF_8)
      LocalFileSystem.getInstance().refreshAndFindFileByNioFile(file)?.let(CobaltWorkspaceManager::rememberDir)
      CobaltWorkspaceManager.notify(project, CobaltWorkspaceBundle.message("workspace.saved", folders.size, file.fileName.toString()))
    } catch (ex: Exception) {
      CobaltWorkspaceManager.notify(
        project,
        CobaltWorkspaceBundle.message("workspace.save.failed", ex.message ?: ex.javaClass.simpleName),
        NotificationType.ERROR,
      )
    }
  }
}

/** In a project window, the action attaches the folders of the workspace. On the welcome screen, it opens them as a project. */
class OpenWorkspaceAction : AnAction() {
  override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

  override fun actionPerformed(e: AnActionEvent) {
    val project = e.project
    val descriptor = FileChooserDescriptorFactory.createSingleFileDescriptor("cobalt-workspace").apply {
      title = CobaltWorkspaceBundle.message("workspace.chooser.open.title")
    }
    val chosen = FileChooser.chooseFile(descriptor, project, CobaltWorkspaceManager.lastDir()) ?: return
    CobaltWorkspaceManager.rememberDir(chosen)
    val folders = try {
      val content = Files.readString(Path.of(chosen.path), StandardCharsets.UTF_8)
      CobaltWorkspaceManager.parseWorkspace(content)
    } catch (ex: Exception) {
      CobaltWorkspaceManager.notify(
        project,
        CobaltWorkspaceBundle.message("workspace.open.failed", ex.message ?: ex.javaClass.simpleName),
        NotificationType.ERROR,
      )
      return
    }

    if (project == null) {
      openAsProject(folders, chosen.name)
    }
    else {
      project.service<CobaltWorkspaceScope>().coroutineScope.launch {
        attachFolders(project, folders, chosen.name)
      }
    }
  }

  /** The welcome screen has no project, so the first folder of the workspace becomes the project. */
  private fun openAsProject(folders: List<WorkspaceFolder>, workspaceName: String) {
    val projectFolder = folders.map { Path.of(it.path) }.find(Files::isDirectory)
    if (projectFolder == null) {
      CobaltWorkspaceManager.notify(
        project = null,
        CobaltWorkspaceBundle.message("workspace.open.nothing", workspaceName),
        NotificationType.WARNING,
      )
      return
    }
    service<CoreUiCoroutineScopeHolder>().coroutineScope.launch {
      val project = ProjectUtil.openOrImportAsync(projectFolder, OpenProjectTask {}) ?: return@launch
      project.service<CobaltWorkspaceScope>().coroutineScope.launch {
        attachFolders(project, folders.filter { Path.of(it.path) != projectFolder }, workspaceName)
      }
    }
  }

  /** Attaches each folder. A folder that fails does not stop the others, and one notification names the failed folders. */
  private suspend fun attachFolders(project: Project, folders: List<WorkspaceFolder>, workspaceName: String) {
    var attached = 0
    var missing = 0
    val failed = mutableListOf<String>()
    for (folder in folders) {
      val dir = Path.of(folder.path)
      if (!Files.isDirectory(dir)) {
        missing++
        continue
      }
      if (CobaltWorkspaceManager.isAttached(project, dir)) continue
      if (CobaltWorkspaceManager.attachFolder(project, dir)) {
        attached++
      }
      else {
        failed += folder.name
      }
    }
    if (failed.isNotEmpty()) {
      CobaltWorkspaceManager.notify(
        project,
        CobaltWorkspaceBundle.message("workspace.open.failed.folders", workspaceName, failed.joinToString("\n")),
        NotificationType.ERROR,
      )
    }
    CobaltWorkspaceManager.notify(project, CobaltWorkspaceBundle.message("workspace.open.summary", attached, workspaceName))
    if (missing > 0) {
      CobaltWorkspaceManager.notify(
        project,
        CobaltWorkspaceBundle.message("workspace.open.missing", missing, workspaceName),
        NotificationType.WARNING,
      )
    }
  }
}
