package dev.cobalt.web.lsp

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
import dev.cobalt.web.WebBundle
import java.util.Collections
import java.util.WeakHashMap

private val WEB_EXTENSIONS = setOf("js", "mjs", "cjs", "ts", "mts", "cts", "jsx", "tsx")
private val notifiedProjects: MutableSet<Project> = Collections.newSetFromMap(WeakHashMap())

class WebLspIntegrationProvider : LspIntegrationProvider {
  override fun fileOpened(project: Project, file: VirtualFile, clientStarter: LspIntegrationProvider.LspClientStarter) {
    if (isWebFile(file)) {
      clientStarter.ensureClientStarted(WebLspServerDescriptor(project))
    }
  }

  override fun createWidgetItem(lspClient: LspClient, currentFile: VirtualFile?): LspClientWidgetItem {
    return LspClientWidgetItem(lspClient, currentFile, AllIcons.General.Language)
  }
}

class WebLspServerDescriptor(project: Project) : ProjectWideLspClientDescriptor(project, "TypeScript / React") {
  override fun isSupportedFile(file: VirtualFile): Boolean = isWebFile(file)

  override fun createCommandLine(): GeneralCommandLine {
    val binary = findTsLanguageServerPath()
    if (binary == null) {
      val msg = WebBundle.message("web.lsp.executable.not.found")
      val shouldNotify = synchronized(notifiedProjects) { notifiedProjects.add(project) }
      if (shouldNotify) {
        NotificationGroupManager.getInstance()
          .getNotificationGroup("Cobalt Web LSP")
          ?.createNotification(WebBundle.message("web.lsp.notification.title"), msg, NotificationType.WARNING)
          ?.notify(project)
      }
      throw ExecutionException(msg)
    }
    return GeneralCommandLine(binary, "--stdio")
  }
}

private fun isWebFile(file: VirtualFile): Boolean = file.extension?.lowercase() in WEB_EXTENSIONS

private fun findTsLanguageServerPath(): String? {
  val explicit = System.getProperty("cobalt.web.tsserver.path")
  if (!explicit.isNullOrBlank()) return explicit
  return PathEnvironmentVariableUtil.findFirst("typescript-language-server")?.toString()
}
