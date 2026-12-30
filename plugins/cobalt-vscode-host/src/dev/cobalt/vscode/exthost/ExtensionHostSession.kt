package dev.cobalt.vscode.exthost

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.OSProcessHandler
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessListener
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.io.NioFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.milliseconds

private val LOG = logger<ExtensionHostSession>()
private const val CONNECT_TIMEOUT_MS = 30_000
private const val EXIT_TIMEOUT_MS = 5_000L
private const val LOG_LEVEL_INFO = 3
private const val NORMAL_ACTIVATION = 0

/** Calls that ask for a list. Cobalt has nothing to offer yet, and VS Code expects an empty list. */
private val EMPTY_LIST_CALLS = setOf(
  "MainThreadLanguageModelTools.\$getTools",
  "MainThreadAuthentication.\$getAccounts",
  "MainThreadLanguageModels.\$selectChatModels",
)

/**
 * Runs the extension host of VS Code and has the role of the main thread of VS Code: it answers the calls of the host with features of the IDE.
 * [hostHome] is an unpacked VS Code server, which brings its own Node.
 */
internal class ExtensionHostSession(
  private val project: Project,
  private val hostHome: Path,
  private val userData: Path,
  private val extensions: List<ExtensionDescription>,
) : HostCallHandler {
  private val registeredCommands: MutableSet<String> = ConcurrentHashMap.newKeySet()
  private val unsupportedCalls: MutableSet<String> = ConcurrentHashMap.newKeySet()
  private val extensionsById = extensions.associateBy { it.id.lowercase() }
  private val languages = FileLanguages()

  private val openedLanguages = Channel<String>(Channel.UNLIMITED)

  @Volatile
  private var connection: ExtensionHostConnection? = null
  @Volatile
  private var documents: DocumentLink? = null

  /** Runs until the extension host exits. [onStarted] tells that commands can run. */
  suspend fun run(onStarted: () -> Unit) {
    val proxyIds = withContext(Dispatchers.IO) {
      languages.addBuiltIn()
      extensions.forEach { languages.add(it.languages) }
      ProxyIds.read(hostHome.resolve("out/vs/workbench/api/node/extensionHostProcess.js"))
    }
    val socketFolder = withContext(Dispatchers.IO) { Files.createTempDirectory("cobalt-exthost") }
    var process: OSProcessHandler? = null
    try {
      val socket = socketFolder.resolve("host.sock")
      val channel = ServerSocketChannel.open(StandardProtocolFamily.UNIX).use { server ->
        withContext(Dispatchers.IO) {
          server.bind(UnixDomainSocketAddress.of(socket))
          // Without the server, the wait for the connection ends at once.
          process = startProcess(socket, onExit = server::close)
        }
        accept(server)
      }
      val connection = ExtensionHostConnection(channel, proxyIds, this)
      this.connection = connection
      connection.run(initData()) {
        startExtensions(connection)
        onStarted()
        for (language in openedLanguages) activateByEvent(connection, "onLanguage:$language")
      }
    }
    finally {
      connection = null
      // The EDT can wait for this session while the project closes, so the session does not wait for the EDT.
      documents?.let { link -> ApplicationManager.getApplication().invokeLater({ Disposer.dispose(link) }, ModalityState.any()) }
      withContext(NonCancellable + Dispatchers.IO) {
        process?.let { if (!it.waitFor(EXIT_TIMEOUT_MS)) it.destroyProcess() }
        NioFiles.deleteRecursively(socketFolder)
      }
    }
  }

  fun commands(): List<ExtensionCommand> = extensions.flatMap { it.commands }

  /** Starts the extension that owns the command first, as VS Code does. */
  suspend fun runCommand(id: String, arguments: List<JsonElement> = emptyList()): RpcValue {
    val connection = connection ?: throw ExtensionHostException("The extension host does not run")
    activateByEvent(connection, "onCommand:$id")
    if (id !in registeredCommands) throw ExtensionHostException("command '$id' not found")
    return connection.call("ExtHostCommands", "\$executeContributedCommand", JsonPrimitive(id), *arguments.toTypedArray())
  }

  private suspend fun accept(server: ServerSocketChannel): SocketChannel =
    withTimeout(CONNECT_TIMEOUT_MS.milliseconds) { runInterruptible(Dispatchers.IO) { server.accept() } }

  private fun startProcess(socket: Path, onExit: () -> Unit): OSProcessHandler {
    val node = hostHome.resolve("node").takeIf { Files.isRegularFile(it) } ?: hostHome.resolve("node.exe")
    val commandLine = GeneralCommandLine(node.toString(), hostHome.resolve("out/bootstrap-fork.js").toString(), "--type=extensionHost", "--skipWorkspaceStorageLock")
      .withWorkingDirectory(project.basePath?.let(Path::of) ?: hostHome)
      .withCharset(Charsets.UTF_8)
    val processId = ProcessHandle.current().pid().toString()
    // An inherited variable of another VS Code would connect the host to that window.
    val environment = commandLine.parentEnvironment.filterKeys { !it.startsWith("VSCODE_") && !it.startsWith("ELECTRON_") && it != "NODE_OPTIONS" }
    commandLine.withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.NONE)
      .withEnvironment(environment)
      .withEnvironment("VSCODE_ESM_ENTRYPOINT", "vs/workbench/api/node/extensionHostProcess")
      .withEnvironment("VSCODE_EXTHOST_IPC_HOOK", socket.toString())
      .withEnvironment("VSCODE_HANDLES_UNCAUGHT_ERRORS", "true")
      .withEnvironment("VSCODE_NLS_CONFIG", JsonObject().apply {
        for (key in listOf("userLocale", "osLocale", "resolvedLanguage")) addProperty(key, "en")
        addProperty("defaultMessagesFile", hostHome.resolve("out/nls.messages.json").toString())
      }.toString())
      .withEnvironment("VSCODE_PARENT_PID", processId)
      .withEnvironment("VSCODE_PID", processId)
    val handler = OSProcessHandler(commandLine)
    handler.addProcessListener(object : ProcessListener {
      override fun onTextAvailable(event: ProcessEvent, outputType: Key<*>) {
        event.text.trim().takeIf { it.isNotEmpty() }?.let { LOG.info("[extension host] $it") }
      }

      override fun processTerminated(event: ProcessEvent) {
        LOG.info("The extension host exited with code ${event.exitCode}")
        onExit()
      }
    })
    handler.startNotify()
    return handler
  }

  private suspend fun startExtensions(connection: ExtensionHostConnection) {
    connection.notify("ExtHostConfiguration", "\$initializeConfiguration", configuration())
    connection.notify("ExtHostWorkspace", "\$initializeWorkspace", workspace(withFolders = true) ?: JsonNull.INSTANCE, JsonPrimitive(1), JsonPrimitive(true))
    val noTelemetry = JsonObject().apply {
      addProperty("usage", false)
      addProperty("error", false)
    }
    connection.notify("ExtHostTelemetry", "\$initializeTelemetryLevel", JsonPrimitive(0), JsonPrimitive(false), noTelemetry)
    val documents = DocumentLink(project, connection) { languages.languageOf(it.name) }
    this.documents = documents
    documents.languageListener = { openedLanguages.trySend(it) }
    withContext(Dispatchers.EDT) { documents.start() }
    val noChange = JsonObject().apply {
      addProperty("versionId", 1)
      for (key in listOf("toRemove", "toAdd", "myToRemove", "myToAdd")) add(key, JsonArray())
      add("addActivationEvents", JsonObject())
    }
    connection.call("ExtHostExtensionService", "\$startExtensionHost", noChange)
    activateByEvent(connection, "*")
    activateByEvent(connection, "onStartupFinished")
  }

  private suspend fun activateByEvent(connection: ExtensionHostConnection, event: String) {
    connection.call("ExtHostExtensionService", "\$activateByEvent", JsonPrimitive(event), JsonPrimitive(NORMAL_ACTIVATION))
  }

  override suspend fun handle(proxy: String, method: String, arguments: List<RpcValue>): RpcValue {
    fun argument(index: Int): JsonElement = arguments.getOrNull(index).json()
    when (val call = "$proxy.$method") {
      "MainThreadCommands.\$registerCommand" -> registeredCommands.add(argument(0).asString)
      "MainThreadCommands.\$unregisterCommand" -> registeredCommands.remove(argument(0).asString)
      "MainThreadCommands.\$fireCommandActivationEvent" -> connection?.let { activateByEvent(it, "onCommand:${argument(0).asString}") }
      "MainThreadCommands.\$getCommands" -> return RpcValue.Json(jsonArray((registeredCommands + commands().map { it.id }).map(::JsonPrimitive)))
      "MainThreadCommands.\$executeCommand" -> return executeCommand(argument(0).asString, (argument(1) as? JsonArray)?.toList().orEmpty())
      "MainThreadTextEditors.\$tryApplyEdits" -> {
        val edits = argument(2).objects().map(::textEdit)
        return edit { it.applyEditorEdits(argument(0).asString, argument(1).asInt, edits) }
      }
      "MainThreadBulkEdits.\$tryApplyWorkspaceEdit" -> {
        val edits = documentEdits(argument(0).asJsonObject)
        return edit { it.applyEdits(edits) }
      }
      "MainThreadExtensionService.\$getExtension" ->
        return extensionsById[argument(0).asString.lowercase()]?.let { RpcValue.Json(it.toJson()) } ?: RpcValue.Undefined
      "MainThreadExtensionService.\$onDidActivateExtension" -> LOG.info("Activated ${argument(0).asJsonObject.string("value")}")
      "MainThreadExtensionService.\$onExtensionActivationError" ->
        LOG.warn("Cannot activate ${argument(0).asJsonObject.string("value")}: ${argument(1)}")
      "MainThreadExtensionService.\$onExtensionRuntimeError", "MainThreadErrors.\$onUnexpectedError" -> LOG.warn("An extension reported an error: ${arguments.map { it.json() }}")
      "MainThreadConsole.\$logExtensionHostMessage" -> LOG.info("[extension console] ${argument(0).asJsonObject.string("arguments")}")
      "MainThreadLogger.\$log" -> argument(1).takeIf { it is JsonArray }?.asJsonArray?.forEach { LOG.info("[extension log] $it") }
      "MainThreadWindow.\$getInitialState" -> return RpcValue.Json(JsonObject().apply {
        addProperty("isFocused", true)
        addProperty("isActive", true)
      })
      in EMPTY_LIST_CALLS -> return RpcValue.Json(JsonArray())
      else -> if (unsupportedCalls.add(call)) LOG.info("Cobalt does not support the call $call of VS Code yet")
    }
    return RpcValue.Undefined
  }

  private suspend fun executeCommand(id: String, arguments: List<JsonElement>): RpcValue {
    // This command only controls when VS Code shows a menu or a key binding.
    if (id == "setContext") return RpcValue.Undefined
    return runCommand(id, arguments)
  }

  private suspend fun edit(action: (DocumentLink) -> Boolean): RpcValue {
    val documents = documents ?: return RpcValue.Json(JsonPrimitive(false))
    return RpcValue.Json(JsonPrimitive(withContext(Dispatchers.EDT) { action(documents) }))
  }

  private fun documentEdits(workspaceEdit: JsonObject): List<HostDocumentEdit> = workspaceEdit.objects("edits").map { edit ->
    val textEdit = edit.objectAt("textEdit")
    if (textEdit == null || textEdit.get("insertAsSnippet")?.asBoolean == true) {
      throw ExtensionHostException("Cobalt does not support file, notebook and snippet edits of an extension yet")
    }
    HostDocumentEdit(edit.getAsJsonObject("resource"), edit.get("versionId")?.takeIf { it.isJsonPrimitive }?.asInt, listOf(textEdit(textEdit)))
  }

  /** The text is `null` when the edit deletes the range. */
  private fun textEdit(edit: JsonObject): HostTextEdit {
    val range = edit.getAsJsonObject("range")
    return HostTextEdit(range.get("startLineNumber").asInt, range.get("startColumn").asInt, range.get("endLineNumber").asInt, range.get("endColumn").asInt, edit.string("text").orEmpty())
  }

  private fun configuration(): JsonObject {
    val defaults = extensions.map { it.settingDefaults() }.fold(emptyMap<String, JsonElement>()) { all, next -> all + next }
    val contents = JsonObject()
    for ((key, value) in defaults) {
      val names = key.split('.')
      // A setting can have the name of a section of another setting. The section wins then, as it holds more.
      val section = names.dropLast(1).fold(contents) { parent, name -> parent.objectAt(name) ?: JsonObject().also { parent.add(name, it) } }
      if (section.get(names.last()) !is JsonObject) section.add(names.last(), value)
    }
    return JsonObject().apply {
      add("defaults", configurationModel(contents, defaults.keys))
      for (layer in listOf("policy", "application", "userLocal", "userRemote", "workspace")) add(layer, configurationModel(JsonObject(), emptySet()))
      add("folders", JsonArray())
      add("configurationScopes", JsonArray())
    }
  }

  private fun configurationModel(contents: JsonObject, keys: Set<String>) = JsonObject().apply {
    add("contents", contents)
    add("keys", jsonArray(keys.map(::JsonPrimitive)))
    add("overrides", JsonArray())
  }

  private fun workspace(withFolders: Boolean): JsonObject? {
    val folder = project.guessProjectDir() ?: return null
    return JsonObject().apply {
      addProperty("id", project.locationHash)
      addProperty("name", project.name)
      addProperty("transient", false)
      add("configuration", JsonNull.INSTANCE)
      addProperty("isUntitled", false)
      if (withFolders) add("folders", jsonArray(listOf(JsonObject().apply {
        add("uri", fileUri(folder.path))
        addProperty("name", folder.name)
        addProperty("index", 0)
      })))
    }
  }

  private fun initData(): JsonObject = JsonObject().apply {
    addProperty("version", productVersion)
    addProperty("parentPid", ProcessHandle.current().pid())
    add("environment", JsonObject().apply {
      addProperty("isExtensionDevelopmentDebug", false)
      addProperty("appName", "Cobalt")
      addProperty("appHost", "desktop")
      add("appRoot", fileUri(hostHome))
      addProperty("appLanguage", "en")
      addProperty("isExtensionTelemetryLoggingOnly", false)
      addProperty("appUriScheme", "cobalt")
      add("globalStorageHome", fileUri(userData.resolve("globalStorage")))
      add("workspaceStorageHome", fileUri(userData.resolve("workspaceStorage")))
      add("extensionLogLevel", JsonArray())
    })
    add("workspace", workspace(withFolders = false) ?: JsonNull.INSTANCE)
    add("extensions", JsonObject().apply {
      addProperty("versionId", 1)
      add("allExtensions", jsonArray(extensions.map { it.toJson() }))
      add("activationEvents", JsonObject().apply {
        for (extension in extensions) extension.activationEvents().takeIf { it.isNotEmpty() }?.let { add(extension.id.lowercase(), jsonArray(it.map(::JsonPrimitive))) }
      })
      add("myExtensions", jsonArray(extensions.map { it.identifier() }))
    })
    // Cobalt sends no telemetry. The API needs values, so each session gets new ones that identify nobody.
    add("telemetryInfo", JsonObject().apply {
      addProperty("sessionId", UUID.randomUUID().toString())
      addProperty("machineId", UUID.randomUUID().toString())
      addProperty("sqmId", "")
      addProperty("devDeviceId", "")
      addProperty("firstSessionDate", "")
    })
    addProperty("logLevel", LOG_LEVEL_INFO)
    add("loggers", JsonArray())
    add("logsLocation", fileUri(userData.resolve("logs")))
    addProperty("autoStart", false)
    add("remote", JsonObject().apply {
      addProperty("isRemote", false)
      add("authority", JsonNull.INSTANCE)
      add("connectionData", JsonNull.INSTANCE)
    })
    add("consoleForward", JsonObject().apply {
      addProperty("includeStack", false)
      addProperty("logNative", false)
    })
    addProperty("uiKind", 1)
  }

  private val productVersion: String by lazy {
    JsonParser.parseString(Files.readString(hostHome.resolve("package.json"))).asJsonObject.string("version") ?: error("$hostHome has no version")
  }
}
