package dev.cobalt.cpp.parser

import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.IFileElementType
import dev.cobalt.cpp.CppLanguage

class CppElementType(debugName: String) : IElementType(debugName, CppLanguage) {
  override fun toString(): String = "CppElementType.${super.toString()}"
}

object CppElementTypes {
  val FILE: IFileElementType = IFileElementType("COBALT_CPP_FILE", CppLanguage)
  val NAMESPACE_DECL: IElementType = CppElementType("NAMESPACE_DECL")
  val CLASS_DECL: IElementType = CppElementType("CLASS_DECL")
  val STRUCT_DECL: IElementType = CppElementType("STRUCT_DECL")
  val ENUM_DECL: IElementType = CppElementType("ENUM_DECL")
  val TEMPLATE_DECL: IElementType = CppElementType("TEMPLATE_DECL")
  val BLOCK: IElementType = CppElementType("BLOCK")
}
