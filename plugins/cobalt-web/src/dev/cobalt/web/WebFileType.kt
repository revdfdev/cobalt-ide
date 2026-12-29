package dev.cobalt.web

import com.intellij.icons.AllIcons
import com.intellij.openapi.fileTypes.LanguageFileType
import javax.swing.Icon

object WebFileType : LanguageFileType(WebLanguage) {
  override fun getName(): String = "CobaltWeb"
  override fun getDescription(): String = WebBundle.message("web.filetype.description")
  override fun getDefaultExtension(): String = "tsx"
  override fun getIcon(): Icon = AllIcons.General.Language
}
