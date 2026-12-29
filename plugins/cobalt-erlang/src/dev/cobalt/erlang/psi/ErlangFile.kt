package dev.cobalt.erlang.psi

import com.intellij.extapi.psi.PsiFileBase
import com.intellij.openapi.fileTypes.FileType
import com.intellij.psi.FileViewProvider
import dev.cobalt.erlang.ErlangFileType
import dev.cobalt.erlang.ErlangLanguage

class ErlangFile(viewProvider: FileViewProvider) : PsiFileBase(viewProvider, ErlangLanguage) {
  override fun getFileType(): FileType = ErlangFileType
  override fun toString(): String = "Erlang File"
}
