package dev.cobalt.erlang

import com.intellij.lang.Language

object ErlangLanguage : Language("Erlang") {
  private fun readResolve(): Any = ErlangLanguage
  override fun getDisplayName(): String = "Erlang"
  override fun isCaseSensitive(): Boolean = true
}
