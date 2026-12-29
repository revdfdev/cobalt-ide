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

private val TS_EXTENSIONS = setOf("js", "mjs", "cjs", "ts", "mts", "cts", "jsx", "tsx")
private val VUE_EXTENSIONS = setOf("vue")
private val SVELTE_EXTENSIONS = setOf("svelte")
private val CSS_EXTENSIONS = setOf("css", "scss", "sass", "less")
private val HTML_EXTENSIONS = setOf("html", "htm")
private val ALL_WEB_EXTENSIONS = TS_EXTENSIONS + VUE_EXTENSIONS + SVELTE_EXTENSIONS + CSS_EXTENSIONS + HTML_EXTENSIONS
private val notifiedByProject: MutableMap<Project, MutableSet<String>> = Collections.synchronizedMap(WeakHashMap())

class WebLspIntegrationProvider : LspIntegrationProvider {
  override fun fileOpened(project: Project, file: VirtualFile, clientStarter: LspIntegrationProvider.LspClientStarter) {
    val ext = file.extension?.lowercase() ?: return
    when (ext) {
      in TS_EXTENSIONS -> clientStarter.ensureClientStarted(WebLspServerDescriptor(project))
      in VUE_EXTENSIONS -> clientStarter.ensureClientStarted(VueLspServerDescriptor(project))
      in SVELTE_EXTENSIONS -> clientStarter.ensureClientStarted(SvelteLspServerDescriptor(project))
      in CSS_EXTENSIONS -> clientStarter.ensureClientStarted(CssLspServerDescriptor(project))
      in HTML_EXTENSIONS -> clientStarter.ensureClientStarted(HtmlLspServerDescriptor(project))
    }
  }

  override fun createWidgetItem(lspClient: LspClient, currentFile: VirtualFile?): LspClientWidgetItem {
    return LspClientWidgetItem(lspClient, currentFile, AllIcons.General.Language)
  }
}

class WebLspServerDescriptor(project: Project) : ProjectWideLspClientDescriptor(project, "TypeScript / React / Node / Next / Nest") {
  override fun isSupportedFile(file: VirtualFile): Boolean = file.extension?.lowercase() in TS_EXTENSIONS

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

  override fun createCommandLine(): GeneralCommandLine =
    resolveServerCommand(project, "ts", "cobalt.web.tsserver.path", "typescript-language-server", "web.lsp.executable.not.found")
}

class VueLspServerDescriptor(project: Project) : ProjectWideLspClientDescriptor(project, "Vue") {
  override fun isSupportedFile(file: VirtualFile): Boolean = file.extension?.lowercase() in VUE_EXTENSIONS
  override fun getLanguageId(file: VirtualFile): String = "vue"
  override val lspCustomization: LspCustomization = object : LspCustomization() {
    override val semanticTokensCustomizer: LspSemanticTokensCustomizer = WebSemanticTokensSupport()
  }
  override fun createCommandLine(): GeneralCommandLine =
    resolveServerCommand(project, "vue", "cobalt.web.vue.path", "vue-language-server", "web.lsp.vue.not.found")
}

class SvelteLspServerDescriptor(project: Project) : ProjectWideLspClientDescriptor(project, "Svelte") {
  override fun isSupportedFile(file: VirtualFile): Boolean = file.extension?.lowercase() in SVELTE_EXTENSIONS
  override fun getLanguageId(file: VirtualFile): String = "svelte"
  override val lspCustomization: LspCustomization = object : LspCustomization() {
    override val semanticTokensCustomizer: LspSemanticTokensCustomizer = WebSemanticTokensSupport()
  }
  override fun createCommandLine(): GeneralCommandLine =
    resolveServerCommand(project, "svelte", "cobalt.web.svelte.path", "svelteserver", "web.lsp.svelte.not.found")
}

class CssLspServerDescriptor(project: Project) : ProjectWideLspClientDescriptor(project, "CSS / SCSS / LESS") {
  override fun isSupportedFile(file: VirtualFile): Boolean = file.extension?.lowercase() in CSS_EXTENSIONS
  override fun getLanguageId(file: VirtualFile): String = when (file.extension?.lowercase()) {
    "scss" -> "scss"
    "sass" -> "sass"
    "less" -> "less"
    else -> "css"
  }
  override val lspCustomization: LspCustomization = object : LspCustomization() {
    override val semanticTokensCustomizer: LspSemanticTokensCustomizer = WebSemanticTokensSupport()
  }
  override fun createCommandLine(): GeneralCommandLine =
    resolveServerCommand(project, "css", "cobalt.web.css.path", "vscode-css-language-server", "web.lsp.css.not.found")
}

class HtmlLspServerDescriptor(project: Project) : ProjectWideLspClientDescriptor(project, "HTML") {
  override fun isSupportedFile(file: VirtualFile): Boolean = file.extension?.lowercase() in HTML_EXTENSIONS
  override fun getLanguageId(file: VirtualFile): String = "html"
  override val lspCustomization: LspCustomization = object : LspCustomization() {
    override val semanticTokensCustomizer: LspSemanticTokensCustomizer = WebSemanticTokensSupport()
  }
  override fun createCommandLine(): GeneralCommandLine =
    resolveServerCommand(project, "html", "cobalt.web.html.path", "vscode-html-language-server", "web.lsp.html.not.found")
}

private fun resolveServerCommand(
  project: Project,
  kind: String,
  sysProp: String,
  binaryName: String,
  bundleKey: String,
): GeneralCommandLine {
  val explicit = System.getProperty(sysProp)
  val binary = if (!explicit.isNullOrBlank()) explicit else PathEnvironmentVariableUtil.findFirst(binaryName)?.toString()
  if (binary == null) {
    val msg = WebBundle.message(bundleKey)
    val shouldNotify = synchronized(notifiedByProject) {
      notifiedByProject.getOrPut(project) { HashSet() }.add(kind)
    }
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

internal fun isWebFile(file: VirtualFile): Boolean = file.extension?.lowercase() in ALL_WEB_EXTENSIONS
