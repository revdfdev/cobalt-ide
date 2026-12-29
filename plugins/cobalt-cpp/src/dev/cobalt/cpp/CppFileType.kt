package dev.cobalt.cpp

import com.intellij.icons.AllIcons
import com.intellij.openapi.fileTypes.LanguageFileType
import javax.swing.Icon

object CppFileType : LanguageFileType(CppLanguage) {
  override fun getName(): String = "CobaltCpp"
  override fun getDescription(): String = CppBundle.message("cpp.filetype.description")
  override fun getDefaultExtension(): String = "cpp"
  override fun getIcon(): Icon = AllIcons.General.Language
}
