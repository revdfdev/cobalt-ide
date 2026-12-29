package dev.cobalt.erlang.lsp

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
import dev.cobalt.erlang.ErlangBundle

private val ERLANG_EXTENSIONS = setOf("erl", "hrl", "escript")

class ErlangLspIntegrationProvider : LspIntegrationProvider {
  override fun fileOpened(project: Project, file: VirtualFile, clientStarter: LspIntegrationProvider.LspClientStarter) {
    if (file.extension in ERLANG_EXTENSIONS) {
      clientStarter.ensureClientStarted(ErlangLspServerDescriptor(project))
    }
  }

  override fun createWidgetItem(lspClient: LspClient, currentFile: VirtualFile?): LspClientWidgetItem {
    return LspClientWidgetItem(lspClient, currentFile, AllIcons.General.Language)
  }
}

class ErlangLspServerDescriptor(project: Project) : ProjectWideLspClientDescriptor(project, "Erlang (ELP / erlang_ls)") {
  override fun isSupportedFile(file: VirtualFile): Boolean = file.extension in ERLANG_EXTENSIONS

  override fun createCommandLine(): GeneralCommandLine {
    val binary = findErlangLspPath()
    if (binary == null) {
      val msg = ErlangBundle.message("erlang.lsp.executable.not.found")
      NotificationGroupManager.getInstance()
        .getNotificationGroup("Cobalt Erlang LSP")
        ?.createNotification(ErlangBundle.message("erlang.lsp.notification.title"), msg, NotificationType.WARNING)
        ?.notify(project)
      throw IllegalStateException(msg)
    }
    return if (binary.endsWith("elp")) GeneralCommandLine(binary, "server") else GeneralCommandLine(binary)
  }
}

private fun findErlangLspPath(): String? {
  val explicit = System.getProperty("cobalt.erlang.lsp.path")
  if (!explicit.isNullOrBlank()) return explicit
  return PathEnvironmentVariableUtil.findFirst("elp")?.toString()
    ?: PathEnvironmentVariableUtil.findFirst("erlang_ls")?.toString()
}
