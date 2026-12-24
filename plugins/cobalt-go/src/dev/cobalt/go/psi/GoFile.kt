package dev.cobalt.go.psi

import com.intellij.extapi.psi.PsiFileBase
import com.intellij.openapi.fileTypes.FileType
import com.intellij.psi.FileViewProvider
import dev.cobalt.go.GoFileType
import dev.cobalt.go.GoLanguage

class GoFile(viewProvider: FileViewProvider) : PsiFileBase(viewProvider, GoLanguage) {
  override fun getFileType(): FileType = GoFileType
  override fun toString(): String = "Go File"
}
