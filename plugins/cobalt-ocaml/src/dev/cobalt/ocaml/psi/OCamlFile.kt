package dev.cobalt.ocaml.psi

import com.intellij.extapi.psi.PsiFileBase
import com.intellij.openapi.fileTypes.FileType
import com.intellij.psi.FileViewProvider
import dev.cobalt.ocaml.OCamlFileType
import dev.cobalt.ocaml.OCamlLanguage

class OCamlFile(viewProvider: FileViewProvider) : PsiFileBase(viewProvider, OCamlLanguage) {
  override fun getFileType(): FileType = OCamlFileType
  override fun toString(): String = "OCaml File"
}
