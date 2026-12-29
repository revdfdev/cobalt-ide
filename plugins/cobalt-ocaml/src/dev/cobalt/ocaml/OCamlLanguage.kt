package dev.cobalt.ocaml

import com.intellij.lang.Language

object OCamlLanguage : Language("OCaml") {
  private fun readResolve(): Any = OCamlLanguage
  override fun getDisplayName(): String = "OCaml"
  override fun isCaseSensitive(): Boolean = true
}
