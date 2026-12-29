package dev.cobalt.cpp.lsp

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
import dev.cobalt.cpp.CppBundle
import java.util.Collections
import java.util.WeakHashMap

private val CPP_EXTENSIONS = setOf("c", "h", "cc", "cpp", "cxx", "c++", "hh", "hpp", "hxx", "h++", "ipp", "tpp")
private val notifiedProjects: MutableSet<Project> = Collections.newSetFromMap(WeakHashMap())

class CppLspIntegrationProvider : LspIntegrationProvider {
  override fun fileOpened(project: Project, file: VirtualFile, clientStarter: LspIntegrationProvider.LspClientStarter) {
    if (isCppFile(file)) {
      clientStarter.ensureClientStarted(CppLspServerDescriptor(project))
    }
  }

  override fun createWidgetItem(lspClient: LspClient, currentFile: VirtualFile?): LspClientWidgetItem {
    return LspClientWidgetItem(lspClient, currentFile, AllIcons.General.Language)
  }
}

class CppLspServerDescriptor(project: Project) : ProjectWideLspClientDescriptor(project, "C/C++ (clangd)") {
  override fun isSupportedFile(file: VirtualFile): Boolean = isCppFile(file)

  override fun createCommandLine(): GeneralCommandLine {
    val binary = findClangdPath()
    if (binary == null) {
      val msg = CppBundle.message("cpp.lsp.executable.not.found")
      val shouldNotify = synchronized(notifiedProjects) { notifiedProjects.add(project) }
      if (shouldNotify) {
        NotificationGroupManager.getInstance()
          .getNotificationGroup("Cobalt C/C++ LSP")
          ?.createNotification(CppBundle.message("cpp.lsp.notification.title"), msg, NotificationType.WARNING)
          ?.notify(project)
      }
      throw ExecutionException(msg)
    }
    return GeneralCommandLine(binary)
  }
}

private fun isCppFile(file: VirtualFile): Boolean = file.extension?.lowercase() in CPP_EXTENSIONS

private fun findClangdPath(): String? {
  val explicit = System.getProperty("cobalt.cpp.clangd.path")
  if (!explicit.isNullOrBlank()) return explicit
  return PathEnvironmentVariableUtil.findFirst("clangd")?.toString()
}
