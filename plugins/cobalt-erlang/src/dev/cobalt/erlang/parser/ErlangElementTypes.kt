package dev.cobalt.erlang.parser

import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.IFileElementType
import dev.cobalt.erlang.ErlangLanguage

class ErlangElementType(debugName: String) : IElementType(debugName, ErlangLanguage) {
  override fun toString(): String = "ErlangElementType.${super.toString()}"
}

object ErlangElementTypes {
  val FILE: IFileElementType = IFileElementType("ERLANG_FILE", ErlangLanguage)
  val ATTRIBUTE: IElementType = ErlangElementType("ATTRIBUTE")
  val FORM: IElementType = ErlangElementType("FORM")
  val TUPLE: IElementType = ErlangElementType("TUPLE")
}
