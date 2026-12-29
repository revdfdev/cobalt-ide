package dev.cobalt.go.lsp

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.icons.AllIcons
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.lsp.api.LspClient
import com.intellij.platform.lsp.api.LspIntegrationProvider
import com.intellij.platform.lsp.api.ProjectWideLspClientDescriptor
import com.intellij.platform.lsp.api.lsWidget.LspClientWidgetItem
import dev.cobalt.go.GoBundle

class GoLspIntegrationProvider : LspIntegrationProvider {
  override fun fileOpened(project: Project, file: VirtualFile, clientStarter: LspIntegrationProvider.LspClientStarter) {
    if (file.extension == "go") {
      clientStarter.ensureClientStarted(GoLspServerDescriptor(project))
    }
  }

  override fun createWidgetItem(lspClient: LspClient, currentFile: VirtualFile?): LspClientWidgetItem {
    return LspClientWidgetItem(lspClient, currentFile, AllIcons.Language.GO)
  }
}

class GoLspServerDescriptor(project: Project) : ProjectWideLspClientDescriptor(project, "Go (gopls)") {
  override fun isSupportedFile(file: VirtualFile): Boolean = file.extension == "go"

  override fun createCommandLine(): GeneralCommandLine {
    val goplsPath = findGoplsPath()
    if (goplsPath == null) {
      val msg = GoBundle.message("go.lsp.executable.not.found")
      NotificationGroupManager.getInstance()
        .getNotificationGroup("Cobalt Go LSP")
        ?.createNotification(GoBundle.message("go.lsp.notification.title"), msg, NotificationType.WARNING)
        ?.notify(project)
      throw IllegalStateException(msg)
    }
    return GeneralCommandLine(goplsPath)
  }
}

private fun findGoplsPath(): String? {
  val explicit = System.getProperty("cobalt.go.gopls.path")
  if (!explicit.isNullOrBlank()) return explicit
  return PathEnvironmentVariableUtil.findFirst("gopls")?.toString()
}
