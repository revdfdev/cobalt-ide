package dev.cobalt.vcs

import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.util.SystemInfo
import org.jetbrains.plugins.terminal.TerminalToolWindowManager
import java.nio.file.Files
import java.nio.file.Path

data class WorkspaceRepo(val name: String, val path: String, val isGitRepo: Boolean)

object CobaltGitUiLauncher {
  fun findGitUi(): String? {
    val explicit = System.getProperty("cobalt.vcs.gitui.path")
    if (!explicit.isNullOrBlank()) return explicit
    val bundled = Path.of(PathManager.getBinPath(), if (SystemInfo.isWindows) "gitui.exe" else "gitui")
    if (Files.isRegularFile(bundled)) return bundled.toString()
    return PathEnvironmentVariableUtil.findFirst("gitui")?.toString()
  }

  fun listRepos(project: Project): List<WorkspaceRepo> {
    val seen = LinkedHashSet<String>()
    val repos = mutableListOf<WorkspaceRepo>()
    for (module in ModuleManager.getInstance(project).modules) {
      for (root in ModuleRootManager.getInstance(module).contentRoots) {
        val path = root.path
        if (seen.add(path)) {
          val isGit = Files.exists(Path.of(path, ".git"))
          repos.add(WorkspaceRepo(root.name, path, isGit))
        }
      }
    }
    if (repos.isEmpty()) {
      project.basePath?.let { base ->
        repos.add(WorkspaceRepo(project.name, base, Files.exists(Path.of(base, ".git"))))
      }
    }
    return repos
  }

  fun launch(project: Project, workingDir: String) {
    val binary = findGitUi()
    if (binary == null) {
      notify(project, CobaltVcsBundle.message("vcs.gitui.missing"), NotificationType.WARNING)
      return
    }
    val tabName = "gitui: ${Path.of(workingDir).fileName?.toString() ?: project.name}"
    val command = quoteCommand(binary)
    try {
      val manager = TerminalToolWindowManager.getInstance(project)
      val widget = manager.createShellWidget(workingDir, tabName, true, false)
      widget.sendCommandToExecute(command)
    } catch (ex: Exception) {
      notify(
        project,
        CobaltVcsBundle.message("vcs.launch.failed", ex.message ?: ex.javaClass.simpleName),
        NotificationType.ERROR,
      )
    }
  }

  private fun quoteCommand(binary: String): String {
    if (!binary.any { it.isWhitespace() }) return binary
    return if (SystemInfo.isWindows) {
      // PowerShell only prints a quoted path. This form starts the program in PowerShell and in cmd.
      "cmd /c \"$binary\""
    } else {
      "'${binary.replace("'", "'\"'\"'")}'"
    }
  }

  fun notify(project: Project, message: String, type: NotificationType = NotificationType.INFORMATION) {
    NotificationGroupManager.getInstance()
      .getNotificationGroup("Cobalt Git")
      ?.createNotification(CobaltVcsBundle.message("vcs.notification.title"), message, type)
      ?.notify(project)
  }
}
