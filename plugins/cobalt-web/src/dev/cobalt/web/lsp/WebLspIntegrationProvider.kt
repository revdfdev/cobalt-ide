package dev.cobalt.web.lsp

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
import dev.cobalt.web.WebBundle
import dev.cobalt.web.highlighting.WebHighlighterColors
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

  override fun getLanguageId(file: VirtualFile): String = when (file.extension?.lowercase()) {
    "js", "mjs", "cjs" -> "javascript"
    "jsx" -> "javascriptreact"
    "ts", "mts", "cts" -> "typescript"
    "tsx" -> "typescriptreact"
    else -> "typescript"
  }

  override val lspCustomization: LspCustomization = object : LspCustomization() {
    override val semanticTokensCustomizer: LspSemanticTokensCustomizer = WebSemanticTokensSupport()
  }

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

private class WebSemanticTokensSupport : LspSemanticTokensSupport() {
  override fun shouldAskServerForSemanticTokens(psiFile: PsiFile): Boolean = true

  override fun getTextAttributesKey(tokenType: String, modifiers: List<String>): TextAttributesKey? = when (tokenType) {
    "keyword" -> WebHighlighterColors.KEYWORD
    "class", "type", "enum" -> DefaultLanguageHighlighterColors.CLASS_NAME
    "interface" -> DefaultLanguageHighlighterColors.INTERFACE_NAME
    "typeParameter" -> DefaultLanguageHighlighterColors.CLASS_REFERENCE
    "function" -> if ("declaration" in modifiers) DefaultLanguageHighlighterColors.FUNCTION_DECLARATION
                  else DefaultLanguageHighlighterColors.FUNCTION_CALL
    "member", "method" -> if ("static" in modifiers) DefaultLanguageHighlighterColors.STATIC_METHOD
                          else DefaultLanguageHighlighterColors.INSTANCE_METHOD
    "namespace" -> DefaultLanguageHighlighterColors.CLASS_REFERENCE
    "parameter" -> DefaultLanguageHighlighterColors.PARAMETER
    "property" -> if ("static" in modifiers || "readonly" in modifiers) DefaultLanguageHighlighterColors.CONSTANT
                  else DefaultLanguageHighlighterColors.INSTANCE_FIELD
    "enumMember" -> DefaultLanguageHighlighterColors.CONSTANT
    "variable" -> if ("readonly" in modifiers && "declaration" !in modifiers) DefaultLanguageHighlighterColors.CONSTANT
                  else DefaultLanguageHighlighterColors.LOCAL_VARIABLE
    "comment" -> if ("documentation" in modifiers) WebHighlighterColors.DOC_COMMENT
                 else WebHighlighterColors.LINE_COMMENT
    "string" -> WebHighlighterColors.STRING
    "number" -> WebHighlighterColors.NUMBER
    "operator" -> WebHighlighterColors.OPERATOR
    else -> super.getTextAttributesKey(tokenType, modifiers)
  }
}

internal fun isWebFile(file: VirtualFile): Boolean = file.extension?.lowercase() in WEB_EXTENSIONS

private fun findTsLanguageServerPath(): String? {
  val explicit = System.getProperty("cobalt.web.tsserver.path")
  if (!explicit.isNullOrBlank()) return explicit
  return PathEnvironmentVariableUtil.findFirst("typescript-language-server")?.toString()
}
