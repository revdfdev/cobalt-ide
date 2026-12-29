package dev.cobalt.erlang.lsp

import com.intellij.execution.ExecutionException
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
import java.nio.file.Path
import java.util.Collections
import java.util.WeakHashMap

private val ERLANG_EXTENSIONS = setOf("erl", "hrl", "escript")
private val notifiedProjects: MutableSet<Project> = Collections.newSetFromMap(WeakHashMap())

class ErlangLspIntegrationProvider : LspIntegrationProvider {
  override fun fileOpened(project: Project, file: VirtualFile, clientStarter: LspIntegrationProvider.LspClientStarter) {
    if (isErlangFile(file)) {
      clientStarter.ensureClientStarted(ErlangLspServerDescriptor(project))
    }
  }

  override fun createWidgetItem(lspClient: LspClient, currentFile: VirtualFile?): LspClientWidgetItem {
    return LspClientWidgetItem(lspClient, currentFile, AllIcons.General.Language)
  }
}

class ErlangLspServerDescriptor(project: Project) : ProjectWideLspClientDescriptor(project, "Erlang (ELP / erlang_ls)") {
  override fun isSupportedFile(file: VirtualFile): Boolean = isErlangFile(file)

  override fun createCommandLine(): GeneralCommandLine {
    val binary = findErlangLspPath()
    if (binary == null) {
      val msg = ErlangBundle.message("erlang.lsp.executable.not.found")
      val shouldNotify = synchronized(notifiedProjects) { notifiedProjects.add(project) }
      if (shouldNotify) {
        NotificationGroupManager.getInstance()
          .getNotificationGroup("Cobalt Erlang LSP")
          ?.createNotification(ErlangBundle.message("erlang.lsp.notification.title"), msg, NotificationType.WARNING)
          ?.notify(project)
      }
      throw ExecutionException(msg)
    }
    return if (isElpBinary(binary)) GeneralCommandLine(binary, "server") else GeneralCommandLine(binary)
  }
}

private fun isErlangFile(file: VirtualFile): Boolean = file.extension?.lowercase() in ERLANG_EXTENSIONS

private fun isElpBinary(binary: String): Boolean {
  val stem = Path.of(binary).fileName.toString().substringBefore('.')
  return stem.equals("elp", ignoreCase = true)
}

private fun findErlangLspPath(): String? {
  val explicit = System.getProperty("cobalt.erlang.lsp.path")
  if (!explicit.isNullOrBlank()) return explicit
  return PathEnvironmentVariableUtil.findFirst("elp")?.toString()
    ?: PathEnvironmentVariableUtil.findFirst("erlang_ls")?.toString()
}
