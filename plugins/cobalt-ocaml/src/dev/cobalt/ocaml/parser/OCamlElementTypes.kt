package dev.cobalt.ocaml.parser

import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.IFileElementType
import dev.cobalt.ocaml.OCamlLanguage

class OCamlElementType(debugName: String) : IElementType(debugName, OCamlLanguage) {
  override fun toString(): String = "OCamlElementType.${super.toString()}"
}

object OCamlElementTypes {
  val FILE: IFileElementType = IFileElementType("OCAML_FILE", OCamlLanguage)
  val LET_BINDING: IElementType = OCamlElementType("LET_BINDING")
  val TYPE_DECL: IElementType = OCamlElementType("TYPE_DECL")
  val MODULE_DECL: IElementType = OCamlElementType("MODULE_DECL")
  val OPEN_DECL: IElementType = OCamlElementType("OPEN_DECL")
  val STRUCT_BLOCK: IElementType = OCamlElementType("STRUCT_BLOCK")
}
