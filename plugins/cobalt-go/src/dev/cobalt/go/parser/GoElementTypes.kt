package dev.cobalt.go.parser

import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.IFileElementType
import dev.cobalt.go.GoLanguage

class GoElementType(debugName: String) : IElementType(debugName, GoLanguage) {
  override fun toString(): String = "GoElementType.${super.toString()}"
}

object GoElementTypes {
  val FILE: IFileElementType = IFileElementType("GO_FILE", GoLanguage)
  val PACKAGE_CLAUSE: IElementType = GoElementType("PACKAGE_CLAUSE")
  val IMPORT_DECL: IElementType = GoElementType("IMPORT_DECL")
  val FUNC_DECL: IElementType = GoElementType("FUNC_DECL")
  val TYPE_DECL: IElementType = GoElementType("TYPE_DECL")
  val VAR_DECL: IElementType = GoElementType("VAR_DECL")
  val CONST_DECL: IElementType = GoElementType("CONST_DECL")
  val BLOCK: IElementType = GoElementType("BLOCK")
}
