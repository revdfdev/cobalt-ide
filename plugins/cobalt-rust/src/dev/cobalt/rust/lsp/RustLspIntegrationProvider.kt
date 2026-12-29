package dev.cobalt.rust.lsp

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
import dev.cobalt.rust.RustBundle
import java.util.Collections
import java.util.WeakHashMap

private val notifiedProjects: MutableSet<Project> = Collections.newSetFromMap(WeakHashMap())

class RustLspIntegrationProvider : LspIntegrationProvider {
  override fun fileOpened(project: Project, file: VirtualFile, clientStarter: LspIntegrationProvider.LspClientStarter) {
    if (isRustFile(file)) {
      clientStarter.ensureClientStarted(RustLspServerDescriptor(project))
    }
  }

  override fun createWidgetItem(lspClient: LspClient, currentFile: VirtualFile?): LspClientWidgetItem {
    return LspClientWidgetItem(lspClient, currentFile, AllIcons.Language.Rust)
  }
}

class RustLspServerDescriptor(project: Project) : ProjectWideLspClientDescriptor(project, "Rust (rust-analyzer)") {
  override fun isSupportedFile(file: VirtualFile): Boolean = isRustFile(file)

  override fun createCommandLine(): GeneralCommandLine {
    val binary = findRustAnalyzerPath()
    if (binary == null) {
      val msg = RustBundle.message("rust.lsp.executable.not.found")
      val shouldNotify = synchronized(notifiedProjects) { notifiedProjects.add(project) }
      if (shouldNotify) {
        NotificationGroupManager.getInstance()
          .getNotificationGroup("Cobalt Rust LSP")
          ?.createNotification(RustBundle.message("rust.lsp.notification.title"), msg, NotificationType.WARNING)
          ?.notify(project)
      }
      throw ExecutionException(msg)
    }
    return GeneralCommandLine(binary)
  }
}

private fun isRustFile(file: VirtualFile): Boolean = file.extension?.lowercase() == "rs"

private fun findRustAnalyzerPath(): String? {
  val explicit = System.getProperty("cobalt.rust.analyzer.path")
  if (!explicit.isNullOrBlank()) return explicit
  return PathEnvironmentVariableUtil.findFirst("rust-analyzer")?.toString()
}
