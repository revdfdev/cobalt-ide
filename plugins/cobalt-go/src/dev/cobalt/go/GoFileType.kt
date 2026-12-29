package dev.cobalt.go

import com.intellij.icons.AllIcons
import com.intellij.openapi.fileTypes.LanguageFileType
import javax.swing.Icon

object GoFileType : LanguageFileType(GoLanguage) {
  override fun getName(): String = "Go"
  override fun getDescription(): String = GoBundle.message("go.filetype.description")
  override fun getDefaultExtension(): String = "go"
  override fun getIcon(): Icon = AllIcons.Language.GO
}
