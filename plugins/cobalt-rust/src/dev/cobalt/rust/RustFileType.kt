package dev.cobalt.rust

import com.intellij.icons.AllIcons
import com.intellij.openapi.fileTypes.LanguageFileType
import javax.swing.Icon

object RustFileType : LanguageFileType(RustLanguage) {
  override fun getName(): String = "Rust"
  override fun getDescription(): String = RustBundle.message("rust.filetype.description")
  override fun getDefaultExtension(): String = "rs"
  override fun getIcon(): Icon = AllIcons.Language.Rust
}
