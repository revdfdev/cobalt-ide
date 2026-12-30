package dev.cobalt.vscode.exthost

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

private const val PLAIN_TEXT = "plaintext"

/** Finds the VS Code language of a file by its name. */
internal class FileLanguages {
  private val byFileName = HashMap<String, String>()
  private val byExtension = HashMap<String, String>()

  /** The VS Code server does not contain the languages of VS Code, so Cobalt has a list of them. */
  fun addBuiltIn() {
    val text = javaClass.classLoader.getResourceAsStream("host/languages.json")?.use { it.readBytes().decodeToString() }
      ?: error("The file host/languages.json is missing")
    add(JsonParser.parseString(text).objects())
  }

  /** Adds the `contributes.languages` of an extension. The first language of a file name stays. */
  fun add(languages: List<JsonObject>) {
    for (language in languages) {
      val id = language.string("id") ?: continue
      language.get("filenames").strings().forEach { byFileName.putIfAbsent(it.lowercase(), id) }
      language.get("extensions").strings().forEach { byExtension.putIfAbsent(it.lowercase(), id) }
    }
  }

  /** The longest extension wins, so `.code-workspace` comes before a shorter one. */
  fun languageOf(fileName: String): String {
    val name = fileName.lowercase()
    byFileName[name]?.let { return it }
    return generateSequence(name.indexOf('.')) { name.indexOf('.', it + 1) }
      .takeWhile { it >= 0 }
      .firstNotNullOfOrNull { byExtension[name.substring(it)] } ?: PLAIN_TEXT
  }
}

private fun JsonElement?.strings(): List<String> = (this as? JsonArray)?.filter { it.isJsonPrimitive }?.map { it.asString }.orEmpty()
