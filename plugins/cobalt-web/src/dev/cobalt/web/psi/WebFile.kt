package dev.cobalt.web.psi

import com.intellij.extapi.psi.PsiFileBase
import com.intellij.openapi.fileTypes.FileType
import com.intellij.psi.FileViewProvider
import dev.cobalt.web.WebFileType
import dev.cobalt.web.WebLanguage

class WebFile(viewProvider: FileViewProvider) : PsiFileBase(viewProvider, WebLanguage) {
  override fun getFileType(): FileType = WebFileType
  override fun toString(): String = "Cobalt Web File"
}
