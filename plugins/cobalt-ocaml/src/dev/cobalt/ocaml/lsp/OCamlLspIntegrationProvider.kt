package dev.cobalt.ocaml.lsp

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
import dev.cobalt.ocaml.OCamlBundle
import java.util.Collections
import java.util.WeakHashMap

private val OCAML_EXTENSIONS = setOf("ml", "mli")
private val notifiedProjects: MutableSet<Project> = Collections.newSetFromMap(WeakHashMap())

class OCamlLspIntegrationProvider : LspIntegrationProvider {
  override fun fileOpened(project: Project, file: VirtualFile, clientStarter: LspIntegrationProvider.LspClientStarter) {
    if (isOCamlFile(file)) {
      clientStarter.ensureClientStarted(OCamlLspServerDescriptor(project))
    }
  }

  override fun createWidgetItem(lspClient: LspClient, currentFile: VirtualFile?): LspClientWidgetItem {
    return LspClientWidgetItem(lspClient, currentFile, AllIcons.General.Language)
  }
}

class OCamlLspServerDescriptor(project: Project) : ProjectWideLspClientDescriptor(project, "OCaml (ocamllsp)") {
  override fun isSupportedFile(file: VirtualFile): Boolean = isOCamlFile(file)

  override fun createCommandLine(): GeneralCommandLine {
    val binary = findOCamlLspPath()
    if (binary == null) {
      val msg = OCamlBundle.message("ocaml.lsp.executable.not.found")
      val shouldNotify = synchronized(notifiedProjects) { notifiedProjects.add(project) }
      if (shouldNotify) {
        NotificationGroupManager.getInstance()
          .getNotificationGroup("Cobalt OCaml LSP")
          ?.createNotification(OCamlBundle.message("ocaml.lsp.notification.title"), msg, NotificationType.WARNING)
          ?.notify(project)
      }
      throw ExecutionException(msg)
    }
    return GeneralCommandLine(binary)
  }
}

private fun isOCamlFile(file: VirtualFile): Boolean = file.extension?.lowercase() in OCAML_EXTENSIONS

private fun findOCamlLspPath(): String? {
  val explicit = System.getProperty("cobalt.ocaml.lsp.path")
  if (!explicit.isNullOrBlank()) return explicit
  return PathEnvironmentVariableUtil.findFirst("ocamllsp")?.toString()
}
