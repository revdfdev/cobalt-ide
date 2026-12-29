package dev.cobalt.ocaml

import com.intellij.icons.AllIcons
import com.intellij.openapi.fileTypes.LanguageFileType
import javax.swing.Icon

object OCamlFileType : LanguageFileType(OCamlLanguage) {
  override fun getName(): String = "OCaml"
  override fun getDescription(): String = OCamlBundle.message("ocaml.filetype.description")
  override fun getDefaultExtension(): String = "ml"
  override fun getIcon(): Icon = AllIcons.General.Language
}
