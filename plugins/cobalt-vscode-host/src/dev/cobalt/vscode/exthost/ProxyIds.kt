package dev.cobalt.vscode.exthost

import java.nio.file.Files
import java.nio.file.Path

/** Some groups have a different name inside the quotes, and they count too. */
private val PROXY = Regex("""\b((?:MainThread|ExtHost)\w+):\w+\("(?:MainThread|ExtHost)\w+"\)""")

/**
 * The numbers of the call groups. Each VS Code version numbers them in the order of the declarations,
 * so they come from the program of the extension host itself.
 */
internal class ProxyIds private constructor(private val names: List<String>) {
  private val ids = names.withIndex().associate { (index, name) -> name to index + 1 }

  fun id(name: String): Int = ids[name] ?: error("This extension host has no $name")

  fun name(id: Int): String? = names.getOrNull(id - 1)

  companion object {
    fun parse(hostProgram: String): ProxyIds {
      val names = PROXY.findAll(hostProgram).map { it.groupValues[1] }.toList()
      check(names.isNotEmpty() && names.size == names.toSet().size) { "This extension host has an unknown format" }
      return ProxyIds(names)
    }

    fun read(hostProgram: Path): ProxyIds = parse(Files.readString(hostProgram))
  }
}
