package dev.cobalt.cpp

import com.intellij.lang.Language

object CppLanguage : Language("CobaltCpp") {
  private fun readResolve(): Any = CppLanguage
  override fun getDisplayName(): String = "C / C++"
  override fun isCaseSensitive(): Boolean = true
}
