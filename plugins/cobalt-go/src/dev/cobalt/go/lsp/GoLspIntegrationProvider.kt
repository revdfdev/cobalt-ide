package dev.cobalt.go.lsp

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.icons.AllIcons
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.lsp.api.LspClient
import com.intellij.platform.lsp.api.LspIntegrationProvider
import com.intellij.platform.lsp.api.ProjectWideLspClientDescriptor
import com.intellij.platform.lsp.api.customization.LspCustomization
import com.intellij.platform.lsp.api.customization.LspSemanticTokensCustomizer
import com.intellij.platform.lsp.api.customization.LspSemanticTokensSupport
import com.intellij.platform.lsp.api.lsWidget.LspClientWidgetItem
import com.intellij.psi.PsiFile
import dev.cobalt.go.GoBundle
import java.util.Collections
import java.util.WeakHashMap

private val notifiedProjects: MutableSet<Project> = Collections.newSetFromMap(WeakHashMap())

class GoLspIntegrationProvider : LspIntegrationProvider {
  override fun fileOpened(project: Project, file: VirtualFile, clientStarter: LspIntegrationProvider.LspClientStarter) {
    if (isGoFile(file)) {
      clientStarter.ensureClientStarted(GoLspServerDescriptor(project))
    }
  }

  override fun createWidgetItem(lspClient: LspClient, currentFile: VirtualFile?): LspClientWidgetItem {
    return LspClientWidgetItem(lspClient, currentFile, AllIcons.Language.GO)
  }
}

class GoLspServerDescriptor(project: Project) : ProjectWideLspClientDescriptor(project, "Go (gopls)") {
  override fun isSupportedFile(file: VirtualFile): Boolean = isGoFile(file)

  override fun getLanguageId(file: VirtualFile): String = "go"

  override val lspCustomization: LspCustomization = object : LspCustomization() {
    override val semanticTokensCustomizer: LspSemanticTokensCustomizer = GoSemanticTokensSupport()
  }

  override fun createCommandLine(): GeneralCommandLine {
    val goplsPath = findGoplsPath()
    if (goplsPath == null) {
      val msg = GoBundle.message("go.lsp.executable.not.found")
      val shouldNotify = synchronized(notifiedProjects) { notifiedProjects.add(project) }
      if (shouldNotify) {
        NotificationGroupManager.getInstance()
          .getNotificationGroup("Cobalt Go LSP")
          ?.createNotification(GoBundle.message("go.lsp.notification.title"), msg, NotificationType.WARNING)
          ?.notify(project)
      }
      throw ExecutionException(msg)
    }
    return GeneralCommandLine(goplsPath)
  }
}

private class GoSemanticTokensSupport : LspSemanticTokensSupport() {
  override fun shouldAskServerForSemanticTokens(psiFile: PsiFile): Boolean = true

  override fun getTextAttributesKey(tokenType: String, modifiers: List<String>): TextAttributesKey? = when (tokenType) {
    "keyword" -> DefaultLanguageHighlighterColors.KEYWORD
    "type", "struct", "class" -> DefaultLanguageHighlighterColors.CLASS_NAME
    "interface" -> DefaultLanguageHighlighterColors.INTERFACE_NAME
    "typeParameter" -> DefaultLanguageHighlighterColors.CLASS_REFERENCE
    "function" -> if ("declaration" in modifiers) DefaultLanguageHighlighterColors.FUNCTION_DECLARATION
                  else DefaultLanguageHighlighterColors.FUNCTION_CALL
    "method" -> if ("static" in modifiers) DefaultLanguageHighlighterColors.STATIC_METHOD
                else DefaultLanguageHighlighterColors.INSTANCE_METHOD
    "namespace" -> DefaultLanguageHighlighterColors.CLASS_REFERENCE
    "parameter" -> DefaultLanguageHighlighterColors.PARAMETER
    "variable" -> if ("readonly" in modifiers) DefaultLanguageHighlighterColors.CONSTANT
                  else DefaultLanguageHighlighterColors.LOCAL_VARIABLE
    "comment" -> if ("documentation" in modifiers) DefaultLanguageHighlighterColors.DOC_COMMENT
                 else DefaultLanguageHighlighterColors.LINE_COMMENT
    "string" -> DefaultLanguageHighlighterColors.STRING
    "number" -> DefaultLanguageHighlighterColors.NUMBER
    "operator" -> DefaultLanguageHighlighterColors.OPERATION_SIGN
    else -> super.getTextAttributesKey(tokenType, modifiers)
  }
}

private fun isGoFile(file: VirtualFile): Boolean = file.extension?.lowercase() == "go"

private fun findGoplsPath(): String? {
  val explicit = System.getProperty("cobalt.go.gopls.path")
  if (!explicit.isNullOrBlank()) return explicit
  return PathEnvironmentVariableUtil.findFirst("gopls")?.toString()
}
