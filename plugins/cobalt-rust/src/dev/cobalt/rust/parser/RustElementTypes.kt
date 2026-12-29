package dev.cobalt.rust.parser

import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.IFileElementType
import dev.cobalt.rust.RustLanguage

class RustElementType(debugName: String) : IElementType(debugName, RustLanguage) {
  override fun toString(): String = "RustElementType.${super.toString()}"
}

object RustElementTypes {
  val FILE: IFileElementType = IFileElementType("RUST_FILE", RustLanguage)
  val FN_ITEM: IElementType = RustElementType("FN_ITEM")
  val STRUCT_ITEM: IElementType = RustElementType("STRUCT_ITEM")
  val ENUM_ITEM: IElementType = RustElementType("ENUM_ITEM")
  val TRAIT_ITEM: IElementType = RustElementType("TRAIT_ITEM")
  val IMPL_ITEM: IElementType = RustElementType("IMPL_ITEM")
  val MOD_ITEM: IElementType = RustElementType("MOD_ITEM")
  val USE_ITEM: IElementType = RustElementType("USE_ITEM")
  val TYPE_ITEM: IElementType = RustElementType("TYPE_ITEM")
  val CONST_ITEM: IElementType = RustElementType("CONST_ITEM")
  val STATIC_ITEM: IElementType = RustElementType("STATIC_ITEM")
  val BLOCK: IElementType = RustElementType("BLOCK")
}
