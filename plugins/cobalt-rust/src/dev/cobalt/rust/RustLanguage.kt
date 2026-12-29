package dev.cobalt.rust

import com.intellij.lang.Language

object RustLanguage : Language("Rust") {
  private fun readResolve(): Any = RustLanguage
  override fun getDisplayName(): String = "Rust"
  override fun isCaseSensitive(): Boolean = true
}
