package dev.cobalt.web

import com.intellij.lang.Language

object WebLanguage : Language("CobaltWeb") {
  private fun readResolve(): Any = WebLanguage
  override fun getDisplayName(): String = "Cobalt Web (JS/TS/React)"
  override fun isCaseSensitive(): Boolean = true
}
