package dev.cobalt.rust.psi

import com.intellij.extapi.psi.PsiFileBase
import com.intellij.openapi.fileTypes.FileType
import com.intellij.psi.FileViewProvider
import dev.cobalt.rust.RustFileType
import dev.cobalt.rust.RustLanguage

class RustFile(viewProvider: FileViewProvider) : PsiFileBase(viewProvider, RustLanguage) {
  override fun getFileType(): FileType = RustFileType
  override fun toString(): String = "Rust File"
}
