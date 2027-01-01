package dev.cobalt.workspace

import com.intellij.notification.NotificationType
import com.intellij.openapi.application.EDT
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.projectImport.ProjectAttachProcessor
import com.intellij.projectImport.ProjectOpenedCallback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * Gives the open dialog the "Add to Workspace" button for a folder that is not an IntelliJ project.
 * The folder gets no `.idea` folder. Its module stays in the `.idea` folder of the open project, see [CobaltWorkspaceManager.addFolder].
 * The platform processors attach a folder that has an `.idea` folder, as in GoLand.
 */
internal class CobaltFolderAttachProcessor : ProjectAttachProcessor() {
  override fun isEnabled(project: Project?, projectDir: Path?, newProject: Project?): Boolean {
    // A null directory asks whether the product can attach folders at all, see [ProjectAttachProcessor.canAttachToProject].
    if (projectDir == null) return true
    return Files.isDirectory(projectDir) && Files.notExists(projectDir.resolve(Project.DIRECTORY_STORE_FOLDER))
  }

  override fun getActionText(project: Project): String = CobaltWorkspaceBundle.message("attach.button")

  override fun getDescription(project: Project): String = CobaltWorkspaceBundle.message("attach.description", project.name)

  override suspend fun attachToProjectAsync(
    project: Project,
    projectDir: Path,
    callback: ProjectOpenedCallback?,
    beforeOpen: (suspend (Project) -> Boolean)?,
  ): Boolean {
    val dir = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(projectDir) ?: return false
    withContext(Dispatchers.EDT) {
      if (project.isDisposed) return@withContext
      val module = try {
        CobaltWorkspaceManager.addFolder(project, dir)
      }
      catch (e: IOException) {
        CobaltWorkspaceManager.notify(project, CobaltWorkspaceBundle.message("workspace.add.failed", dir.name, e.message ?: e.javaClass.simpleName), NotificationType.ERROR)
        return@withContext
      }
      if (module == null) {
        CobaltWorkspaceManager.notify(project, CobaltWorkspaceBundle.message("workspace.already.attached", dir.name), NotificationType.WARNING)
      }
      else {
        CobaltWorkspaceManager.notify(project, CobaltWorkspaceBundle.message("workspace.added", dir.name))
        callback?.projectOpened(project, module)
      }
    }
    // The folder is in the workspace, or it was there already. Either way, no new window opens.
    return true
  }
}
