package dev.cobalt.erlang

import com.intellij.icons.AllIcons
import com.intellij.openapi.fileTypes.LanguageFileType
import javax.swing.Icon

object ErlangFileType : LanguageFileType(ErlangLanguage) {
  override fun getName(): String = "Erlang"
  override fun getDescription(): String = ErlangBundle.message("erlang.filetype.description")
  override fun getDefaultExtension(): String = "erl"
  override fun getIcon(): Icon = AllIcons.General.Language
}
