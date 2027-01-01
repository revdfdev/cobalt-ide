package dev.cobalt.workspace

import com.intellij.ide.impl.OpenProjectTask
import com.intellij.ide.impl.ProjectUtil
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.service
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.platform.ide.CoreUiCoroutineScopeHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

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
    if (CobaltWorkspaceManager.addFolder(project, chosen) != null) {
      CobaltWorkspaceManager.notify(project, CobaltWorkspaceBundle.message("workspace.added", chosen.name))
    } else {
      CobaltWorkspaceManager.notify(
        project,
        CobaltWorkspaceBundle.message("workspace.already.attached", chosen.name),
        NotificationType.WARNING,
      )
    }
  }
}

class RemoveFolderFromWorkspaceAction : AnAction() {
  override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

  override fun update(e: AnActionEvent) {
    val project = e.project
    val file = e.getData(CommonDataKeys.VIRTUAL_FILE)
    val presentation = e.presentation
    presentation.text = templatePresentation.text
    when {
      project == null || file == null -> presentation.isEnabledAndVisible = false
      CobaltWorkspaceManager.isAddedFolder(project, file) -> presentation.isEnabledAndVisible = true
      // The main folder holds the .idea folder of the project, so it stays in the workspace.
      file == project.guessProjectDir() -> {
        presentation.isVisible = true
        presentation.isEnabled = false
        presentation.text = CobaltWorkspaceBundle.message("workspace.remove.main.folder")
      }
      else -> presentation.isEnabledAndVisible = false
    }
  }

  override fun actionPerformed(e: AnActionEvent) {
    val project = e.project ?: return
    val file = e.getData(CommonDataKeys.VIRTUAL_FILE) ?: return
    if (CobaltWorkspaceManager.removeFolder(project, file)) {
      CobaltWorkspaceManager.notify(project, CobaltWorkspaceBundle.message("workspace.removed", file.name))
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
      attachFolders(project, folders, chosen.name)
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
      withContext(Dispatchers.EDT) {
        if (!project.isDisposed) attachFolders(project, folders.filter { Path.of(it.path) != projectFolder }, workspaceName)
      }
    }
  }

  private fun attachFolders(project: Project, folders: List<WorkspaceFolder>, workspaceName: String) {
    var attached = 0
    var missing = 0
    val fs = LocalFileSystem.getInstance()
    for (folder in folders) {
      val vf = fs.refreshAndFindFileByNioFile(Path.of(folder.path))
      if (vf != null && vf.isDirectory) {
        if (CobaltWorkspaceManager.addFolder(project, vf) != null) attached++
      } else {
        missing++
      }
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
