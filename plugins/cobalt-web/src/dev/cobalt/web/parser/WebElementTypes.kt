package dev.cobalt.web.parser

import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.IFileElementType
import dev.cobalt.web.WebLanguage

class WebElementType(debugName: String) : IElementType(debugName, WebLanguage) {
  override fun toString(): String = "WebElementType.${super.toString()}"
}

object WebElementTypes {
  val FILE: IFileElementType = IFileElementType("COBALT_WEB_FILE", WebLanguage)
  val IMPORT_DECL: IElementType = WebElementType("IMPORT_DECL")
  val EXPORT_DECL: IElementType = WebElementType("EXPORT_DECL")
  val FUNCTION_DECL: IElementType = WebElementType("FUNCTION_DECL")
  val CLASS_DECL: IElementType = WebElementType("CLASS_DECL")
  val INTERFACE_DECL: IElementType = WebElementType("INTERFACE_DECL")
  val TYPE_DECL: IElementType = WebElementType("TYPE_DECL")
  val ENUM_DECL: IElementType = WebElementType("ENUM_DECL")
  val VAR_DECL: IElementType = WebElementType("VAR_DECL")
  val BLOCK: IElementType = WebElementType("BLOCK")
}
