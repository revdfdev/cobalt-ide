package dev.cobalt.vscode.exthost

import com.google.gson.GsonBuilder
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import com.intellij.credentialStore.CredentialAttributes
import com.intellij.credentialStore.Credentials
import com.intellij.credentialStore.generateServiceName
import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.openapi.diagnostic.logger
import com.intellij.util.io.DigestUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.HexFormat
import java.util.concurrent.CopyOnWriteArrayList

private val LOG = logger<ExtensionData>()
private const val WORKSPACE_ID_LENGTH = 16
private const val DEFAULT_TARGET = 7
private const val MEMORY_TARGET = 8

/** Two windows can run the same extension, so one window writes a file at a time. */
private val FILE_LOCK = Any()
private val SETTINGS_FORMAT = GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()
private val openData = CopyOnWriteArrayList<ExtensionData>()

/** The stored state, settings and passwords of one extension. The layout of the folder is the one of the first Cobalt host. */
internal class ExtensionData(private val extension: ExtensionDescription, place: Folder, private val notifier: HostNotifier) : CallGroup, AutoCloseable {
  /** [root] holds one folder for each extension. */
  internal class Folder(val root: Path, val workspacePath: String)

  private val folder = place.root.resolve(extension.id)
  val workspaceId: String =
    HexFormat.of().formatHex(DigestUtil.sha256().digest(place.workspacePath.toByteArray())).substring(0, WORKSPACE_ID_LENGTH)
  val globalStorageHome: Path = folder.resolve("globalStorage")
  val workspaceStorageHome: Path = folder.resolve("workspaces")
  val logsFolder: Path = folder.resolve("logs")
  private val globalState = folder.resolve("state.json")
  private val workspaceState = workspaceStorageHome.resolve(workspaceId).resolve("state.json")
  private val settingsFile = folder.resolve("settings.json")
  private val webviewStates = workspaceStorageHome.resolve(workspaceId).resolve("webviews.json")
  private val defaults = extension.settingDefaults()
  /** One thread, so an older value never replaces a newer one. */
  private val storageDispatcher = Dispatchers.IO.limitedParallelism(1)

  @Volatile
  private var settings = JsonObject()

  fun open() {
    val globalFolder = globalStorageHome.resolve(extension.id.lowercase())
    val oldGlobalFolder = folder.resolve("global")
    Files.createDirectories(globalStorageHome)
    Files.createDirectories(logsFolder)
    if (Files.isDirectory(oldGlobalFolder) && !Files.exists(globalFolder)) Files.move(oldGlobalFolder, globalFolder)
    settings = readObject(settingsFile)
    openData.add(this)
  }

  override fun close() {
    openData.remove(this)
  }

  companion object {
    private val PROXIES = setOf("MainThreadStorage", "MainThreadSecretState", "MainThreadConfiguration")
    /** Tells the running extensions about a settings file that the user saved in the editor. */
    fun fileSaved(file: Path) {
      openData.filter { it.settingsFile == file }.forEach(ExtensionData::settingsFileChanged)
    }
  }

  /** A call for another part returns at once. A change of the thread would lose the order of the calls. */
  override suspend fun handle(call: HostCall): RpcValue? = if (call.proxy in PROXIES) withContext(storageDispatcher) { answer(call) } else null

  private fun answer(call: HostCall): RpcValue? = when (call.name) {
    "MainThreadStorage.\$initializeExtensionStorage" -> {
      val state = readObject(if (call.flag(0)) globalState else workspaceState)
      if (state.isEmpty) RpcValue.Undefined else RpcValue.Json(JsonPrimitive(state.toString()))
    }
    "MainThreadStorage.\$setValue" -> {
      val isGlobal = call.flag(0)
      val state = call.json(2)
      write(if (isGlobal) globalState else workspaceState, state)
      if (isGlobal) othersOfThisExtension().forEach { it.notifier.notify("ExtHostStorage", "\$acceptValue", JsonPrimitive(true), call.json(1), JsonPrimitive(state.toString())) }
      RpcValue.Undefined
    }
    "MainThreadStorage.\$registerExtensionStorageKeysToSync" -> RpcValue.Undefined
    "MainThreadSecretState.\$getPassword" ->
      PasswordSafe.instance.getPassword(passwordKey(call.text(1)))?.let { RpcValue.Json(JsonPrimitive(it)) } ?: RpcValue.Undefined
    "MainThreadSecretState.\$setPassword" -> {
      PasswordSafe.instance.set(passwordKey(call.text(1)), Credentials("vscode", call.text(2)))
      passwordChanged(call.text(1))
    }
    "MainThreadSecretState.\$deletePassword" -> {
      PasswordSafe.instance.set(passwordKey(call.text(1)), null)
      passwordChanged(call.text(1))
    }
    "MainThreadConfiguration.\$updateConfigurationOption" -> changeSetting(call.json(0), call.text(1), call.json(2))
    "MainThreadConfiguration.\$removeConfigurationOption" -> changeSetting(call.json(0), call.text(1), null)
    else -> null
  }

  fun setting(key: String): JsonElement? = settings.get(key) ?: defaults[key]

  fun configuration(): JsonObject = JsonObject().apply {
    add("defaults", configurationModel(defaults))
    add("userLocal", configurationModel(settings.entrySet().associate { it.key to it.value }))
    for (layer in listOf("policy", "application", "userRemote", "workspace")) add(layer, configurationModel(emptyMap()))
    add("folders", jsonArray(emptyList()))
    add("configurationScopes", jsonArray(emptyList()))
  }

  /** The user changes the settings in this file. */
  fun createSettingsFile(): Path = synchronized(FILE_LOCK) {
    if (!Files.exists(settingsFile)) write(settingsFile, JsonObject())
    settingsFile
  }

  /** Reads the file again after the user changed it. */
  private fun settingsFileChanged() {
    synchronized(FILE_LOCK) {
      val changed = readObject(settingsFile)
      if (changed == settings) return
      val keys = (changed.keySet() + settings.keySet()).filter { changed.get(it) != settings.get(it) }
      settings = changed
      sendSettings(keys)
    }
  }

  private fun sendSettings(keys: List<String>) {
    val change = JsonObject().apply {
      add("keys", jsonArray(keys.map(::JsonPrimitive)))
      add("overrides", jsonArray(emptyList()))
    }
    notifier.notify("ExtHostConfiguration", "\$acceptConfigurationChanged", configuration(), change)
  }

  fun webviewState(viewType: String): String? = synchronized(FILE_LOCK) { readObject(webviewStates).string(viewType) }

  fun setWebviewState(viewType: String, state: String) {
    synchronized(FILE_LOCK) { write(webviewStates, readObject(webviewStates).apply { addProperty(viewType, state) }) }
  }

  private fun changeSetting(target: JsonElement, key: String, value: JsonElement?): RpcValue {
    val targetNumber = target.takeIf(JsonElement::isJsonPrimitive)?.asInt
    if (targetNumber == DEFAULT_TARGET || targetNumber == MEMORY_TARGET) throw ExtensionHostException("Cobalt cannot change the setting $key in this place")
    synchronized(FILE_LOCK) {
      val changed = readObject(settingsFile)
      if (value == null || value.isJsonNull) changed.remove(key) else changed.add(key, value)
      write(settingsFile, changed)
      for (data in othersOfThisExtension() + this) {
        data.settings = changed
        data.sendSettings(listOf(key))
      }
    }
    return RpcValue.Undefined
  }

  private fun passwordChanged(key: String): RpcValue {
    val change = JsonObject().apply {
      addProperty("extensionId", extension.id.lowercase())
      addProperty("key", key)
    }
    (othersOfThisExtension() + this).forEach { it.notifier.notify("ExtHostSecretState", "\$onDidChangePassword", change) }
    return RpcValue.Undefined
  }

  private fun othersOfThisExtension() = openData.filter { it !== this && it.extension.id == extension.id }

  private fun passwordKey(key: String) = CredentialAttributes(generateServiceName("CobaltVsCodeHost", "${extension.id}:$key"))

  private fun readObject(file: Path): JsonObject = synchronized(FILE_LOCK) {
    if (!Files.isRegularFile(file)) return JsonObject()
    try {
      JsonParser.parseString(Files.readString(file)) as? JsonObject ?: JsonObject()
    }
    catch (e: JsonParseException) {
      // The next change writes a new file, so the user can still get the values of the old one.
      LOG.warn("Cannot read $file", e)
      Files.copy(file, file.resolveSibling("${file.fileName}.damaged"), StandardCopyOption.REPLACE_EXISTING)
      JsonObject()
    }
  }

  private fun write(file: Path, value: JsonElement) = synchronized(FILE_LOCK) {
    Files.createDirectories(file.parent)
    // A new temporary file is readable only by the user.
    val temporary = Files.createTempFile(file.parent, "state", ".tmp")
    try {
      Files.writeString(temporary, if (file == settingsFile) SETTINGS_FORMAT.toJson(value) else value.toString())
      Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }
    catch (e: IOException) {
      throw ExtensionHostException("Cannot write $file: ${e.message}")
    }
    finally {
      Files.deleteIfExists(temporary)
    }
  }
}

/** Turns the keys such as `claude.font.size` into sections. A section wins over a setting with the same name, as it holds more. */
internal fun configurationModel(values: Map<String, JsonElement>): JsonObject {
  val contents = JsonObject()
  for ((key, value) in values) {
    val names = key.split('.')
    val section = names.dropLast(1).fold(contents) { parent, name -> parent.objectAt(name) ?: JsonObject().also { parent.add(name, it) } }
    if (section.get(names.last()) !is JsonObject || value is JsonObject) section.add(names.last(), value)
  }
  return JsonObject().apply {
    add("contents", contents)
    add("keys", jsonArray(values.keys.map(::JsonPrimitive)))
    add("overrides", jsonArray(emptyList()))
  }
}
