package dev.cobalt.rust.lsp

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
import dev.cobalt.rust.RustBundle
import dev.cobalt.rust.highlighting.RustHighlighterColors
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

  override fun getLanguageId(file: VirtualFile): String = "rust"

  override val lspCustomization: LspCustomization = object : LspCustomization() {
    override val semanticTokensCustomizer: LspSemanticTokensCustomizer = RustSemanticTokensSupport()
  }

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

private class RustSemanticTokensSupport : LspSemanticTokensSupport() {
  override fun shouldAskServerForSemanticTokens(psiFile: PsiFile): Boolean = true

  override fun getTextAttributesKey(tokenType: String, modifiers: List<String>): TextAttributesKey? = when (tokenType) {
    "keyword" -> RustHighlighterColors.KEYWORD
    "type", "struct", "class", "union" -> DefaultLanguageHighlighterColors.CLASS_NAME
    "enum" -> DefaultLanguageHighlighterColors.CLASS_NAME
    "interface" -> DefaultLanguageHighlighterColors.INTERFACE_NAME
    "typeParameter" -> DefaultLanguageHighlighterColors.CLASS_REFERENCE
    "function" -> if ("declaration" in modifiers) DefaultLanguageHighlighterColors.FUNCTION_DECLARATION
                  else DefaultLanguageHighlighterColors.FUNCTION_CALL
    "method" -> if ("static" in modifiers) DefaultLanguageHighlighterColors.STATIC_METHOD
                else DefaultLanguageHighlighterColors.INSTANCE_METHOD
    "macro" -> DefaultLanguageHighlighterColors.METADATA
    "namespace" -> DefaultLanguageHighlighterColors.CLASS_REFERENCE
    "parameter" -> DefaultLanguageHighlighterColors.PARAMETER
    "property" -> if ("static" in modifiers || "readonly" in modifiers) DefaultLanguageHighlighterColors.CONSTANT
                  else DefaultLanguageHighlighterColors.INSTANCE_FIELD
    "enumMember" -> DefaultLanguageHighlighterColors.CONSTANT
    "variable" -> if ("readonly" in modifiers && "static" in modifiers) DefaultLanguageHighlighterColors.CONSTANT
                  else DefaultLanguageHighlighterColors.LOCAL_VARIABLE
    "lifetime" -> RustHighlighterColors.LIFETIME
    "decorator" -> DefaultLanguageHighlighterColors.METADATA
    "comment" -> if ("documentation" in modifiers) RustHighlighterColors.DOC_COMMENT
                 else RustHighlighterColors.LINE_COMMENT
    "string" -> RustHighlighterColors.STRING
    "number" -> RustHighlighterColors.NUMBER
    "operator" -> RustHighlighterColors.OPERATOR
    else -> super.getTextAttributesKey(tokenType, modifiers)
  }
}

private fun isRustFile(file: VirtualFile): Boolean = file.extension?.lowercase() == "rs"

private fun findRustAnalyzerPath(): String? {
  val explicit = System.getProperty("cobalt.rust.analyzer.path")
  if (!explicit.isNullOrBlank()) return explicit
  return PathEnvironmentVariableUtil.findFirst("rust-analyzer")?.toString()
}
