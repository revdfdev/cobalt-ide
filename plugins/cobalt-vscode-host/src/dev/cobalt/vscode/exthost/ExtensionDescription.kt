package dev.cobalt.vscode.exthost

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import com.intellij.openapi.diagnostic.logger
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

private val LOG = logger<ExtensionDescription>()

/** [icon] is the name of an icon of VS Code, for example `add`. */
internal data class ExtensionCommand(val id: String, val title: String, val shortTitle: String = title, val icon: String? = null, val enablement: WhenClause = WhenClause.parse(null))

/** One extension as the extension host needs it: the `package.json` plus its place and identifier. */
internal class ExtensionDescription private constructor(val id: String, private val manifest: JsonObject, val folder: Path) {
  private val contributions = manifest.objectAt("contributes") ?: JsonObject()

  val commands: List<ExtensionCommand> = contributions.objects("commands").mapNotNull { command ->
    val commandId = command.string("command") ?: return@mapNotNull null
    val title = command.string("title") ?: commandId
    ExtensionCommand(commandId, command.string("category")?.let { "$it: $title" } ?: title, title, iconName(command.string("icon")), WhenClause.parse(command.string("enablement")))
  }

  val displayName: String = manifest.string("displayName") ?: id
  val hasCode: Boolean = manifest.string("main") != null
  val languages: List<JsonObject> = contributions.objects("languages")
  val sideBarViews: List<ContributedView> = sideBarViews(contributions)
  val hasSecondarySideBar: Boolean = contributions.objectAt("viewsContainers")?.objects("secondarySidebar").orEmpty().isNotEmpty()

  private val submenus = contributions.objects("submenus").associate { it.string("id") to Submenu(it.string("label").orEmpty(), iconName(it.string("icon"))) }
  private val menus = ConcurrentHashMap<String, List<MenuEntry>>()
  private val commandsById = commands.associateBy { it.id }

  fun menu(id: String): List<MenuEntry> = menus.computeIfAbsent(id) { menuEntries(contributions, it) }
  fun submenu(id: String): Submenu? = submenus[id]
  fun command(id: String): ExtensionCommand? = commandsById[id]

  fun identifier(): JsonObject = JsonObject().apply {
    addProperty("value", id)
    addProperty("_lower", id.lowercase())
  }

  fun toJson(): JsonObject = manifest.deepCopy().apply {
    add("identifier", identifier())
    addProperty("isBuiltin", false)
    addProperty("isUserBuiltin", false)
    addProperty("isUnderDevelopment", false)
    addProperty("preRelease", false)
    addProperty("targetPlatform", "undefined")
    add("extensionLocation", fileUri(folder))
  }

  /** VS Code adds an event for each command and view, so the manifest does not name them. */
  fun activationEvents(): List<String> {
    if (!hasCode) return emptyList()
    val declared = (manifest.get("activationEvents") as? JsonArray)?.mapNotNull { it.takeIf(JsonElement::isJsonPrimitive)?.asString }.orEmpty()
    val views = contributions.objectAt("views")?.entrySet().orEmpty().flatMap { (_, views) -> views.objects() }.mapNotNull { it.string("id") }
    val implied = commands.map { "onCommand:${it.id}" } + views.map { "onView:$it" } + languages.mapNotNull { it.string("id") }.map { "onLanguage:$it" }
    return (declared.map { if (it == "onUri") "onUri:${id.lowercase()}" else it } + implied).distinct()
  }

  /** The keys and the default values of the settings of this extension. */
  fun settingDefaults(): Map<String, JsonElement> {
    val sections = contributions.get("configuration")
    val nodes = if (sections is JsonObject) listOf(sections) else sections.objects()
    return nodes.mapNotNull { it.objectAt("properties") }
      .flatMap { it.entrySet() }
      .mapNotNull { (key, setting) -> (setting as? JsonObject)?.let { key to defaultValue(it) } }
      .toMap()
  }

  private fun defaultValue(setting: JsonObject): JsonElement = setting.get("default") ?: when (setting.string("type")) {
    "boolean" -> JsonPrimitive(false)
    "integer", "number" -> JsonPrimitive(0)
    "string" -> JsonPrimitive("")
    "array" -> JsonArray()
    "object" -> JsonObject()
    else -> JsonNull.INSTANCE
  }

  companion object {
    /** Returns `null` for a folder that holds no extension. */
    fun read(folder: Path): ExtensionDescription? {
      val file = folder.resolve("package.json")
      if (!Files.isRegularFile(file)) return null
      return try {
        val texts = folder.resolve("package.nls.json").takeIf { Files.isRegularFile(it) }?.let(::readObject)
        val manifest = readObject(file) ?: return null
        val name = manifest.string("name") ?: return null
        ExtensionDescription("${manifest.string("publisher") ?: "local"}.$name", localize(manifest, texts) as JsonObject, folder)
      }
      catch (e: IOException) {
        LOG.warn("Cannot read $file", e)
        null
      }
      catch (e: JsonParseException) {
        LOG.warn("Cannot read $file", e)
        null
      }
    }

    private fun readObject(file: Path): JsonObject? = JsonParser.parseString(Files.readString(file)) as? JsonObject

    /** The manifest can hold a `%key%` instead of a text. */
    private fun localize(element: JsonElement, texts: JsonObject?): JsonElement = when {
      texts == null -> element
      element is JsonObject -> JsonObject().apply { element.entrySet().forEach { (key, value) -> add(key, localize(value, texts)) } }
      element is JsonArray -> JsonArray().apply { element.forEach { add(localize(it, texts)) } }
      element is JsonPrimitive && element.isString && element.asString.length > 2 && element.asString.startsWith('%') && element.asString.endsWith('%') ->
        when (val text = texts.get(element.asString.trim('%'))) {
          is JsonPrimitive -> text
          is JsonObject -> text.get("message") ?: element
          else -> element
        }
      else -> element
    }
  }
}

/** Reads the name from a text such as `$(add)`. */
private fun iconName(text: String?): String? = text?.takeIf { it.startsWith("$(") && it.endsWith(")") }?.substring(2)?.dropLast(1)

internal fun JsonObject.string(key: String): String? = get(key)?.takeIf { it.isJsonPrimitive }?.asString

internal fun JsonObject.objectAt(key: String): JsonObject? = get(key) as? JsonObject

internal fun JsonObject.objects(key: String): List<JsonObject> = get(key).objects()

internal fun JsonElement?.objects(): List<JsonObject> = (this as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()

internal fun fileUri(path: Path): JsonObject = fileUri(path.toUri().path)

/** The path of a URI starts with `/` on each system, for example `/C:/project`. */
internal fun fileUri(path: String): JsonObject = JsonObject().apply {
  addProperty("\$mid", 1)
  addProperty("scheme", "file")
  addProperty("path", if (path.startsWith('/')) path else "/$path")
}
