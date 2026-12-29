package dev.cobalt.cpp.lsp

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

  override fun getLanguageId(file: VirtualFile): String = when (file.extension?.lowercase()) {
    "c" -> "c"
    else -> "cpp"
  }

  override val lspCustomization: LspCustomization = object : LspCustomization() {
    override val semanticTokensCustomizer: LspSemanticTokensCustomizer = CppSemanticTokensSupport()
  }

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

private class CppSemanticTokensSupport : LspSemanticTokensSupport() {
  override fun shouldAskServerForSemanticTokens(psiFile: PsiFile): Boolean = true

  override fun getTextAttributesKey(tokenType: String, modifiers: List<String>): TextAttributesKey? = when (tokenType) {
    "keyword" -> DefaultLanguageHighlighterColors.KEYWORD
    "type", "struct", "class", "enum" -> DefaultLanguageHighlighterColors.CLASS_NAME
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
    "comment" -> if ("documentation" in modifiers) DefaultLanguageHighlighterColors.DOC_COMMENT
                 else DefaultLanguageHighlighterColors.LINE_COMMENT
    "string" -> DefaultLanguageHighlighterColors.STRING
    "number" -> DefaultLanguageHighlighterColors.NUMBER
    "operator" -> DefaultLanguageHighlighterColors.OPERATION_SIGN
    else -> super.getTextAttributesKey(tokenType, modifiers)
  }
}

private fun isCppFile(file: VirtualFile): Boolean = file.extension?.lowercase() in CPP_EXTENSIONS

private fun findClangdPath(): String? {
  val explicit = System.getProperty("cobalt.cpp.clangd.path")
  if (!explicit.isNullOrBlank()) return explicit
  return PathEnvironmentVariableUtil.findFirst("clangd")?.toString()
}
