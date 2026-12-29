package dev.cobalt.cpp.psi

import com.intellij.extapi.psi.PsiFileBase
import com.intellij.openapi.fileTypes.FileType
import com.intellij.psi.FileViewProvider
import dev.cobalt.cpp.CppFileType
import dev.cobalt.cpp.CppLanguage

class CppFile(viewProvider: FileViewProvider) : PsiFileBase(viewProvider, CppLanguage) {
  override fun getFileType(): FileType = CppFileType
  override fun toString(): String = "C/C++ File"
}
