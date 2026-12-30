package dev.cobalt.vscode.exthost

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.OSProcessHandler
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.process.ProcessOutputType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.guessProjectDir
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.io.NioFiles
import com.intellij.platform.util.coroutines.childScope
import com.intellij.ui.JBColor
import com.intellij.util.concurrency.annotations.RequiresEdt
import dev.cobalt.vscode.CobaltVsCodeBundle
import dev.cobalt.vscode.ui.WebviewPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds

private val LOG = logger<ExtensionHostSession>()
private const val CONNECT_TIMEOUT_MS = 30_000
private const val EXIT_TIMEOUT_MS = 5_000L
private const val LOG_LEVEL_INFO = 3
private const val NORMAL_ACTIVATION = 0
private const val CONTAINS_FILE = "workspaceContains:"

/** Calls that ask for a list. Cobalt has nothing to offer yet, and VS Code expects an empty list. */
private val EMPTY_LIST_CALLS = setOf(
  "MainThreadLanguageModelTools.\$getTools",
  "MainThreadAuthentication.\$getAccounts",
  "MainThreadLanguageModels.\$selectChatModels",
)

/** The events of a session. They come on any thread. */
internal interface SessionListener {
  fun log(line: String)
  /** The extension runs, or the extension host waits for the event that starts it. */
  fun started(milliseconds: Long)
  fun activationFailed(reason: String)
  fun contextChanged()
}

/**
 * Runs one extension in the extension host of VS Code and has the role of the main thread of VS Code: it answers the calls of the host with
 * features of the IDE. [hostHome] is an unpacked VS Code server, which brings its own Node.
 */
internal class ExtensionHostSession(
  private val project: Project,
  private val hostHome: Path,
  private val extension: ExtensionDescription,
  private val data: ExtensionData.Folder,
  private val environment: Map<String, String>,
  private val window: HostWindow,
  private val listener: SessionListener,
) : HostCallHandler {
  private val unsupportedCalls: MutableSet<String> = ConcurrentHashMap.newKeySet()
  private val languages = FileLanguages()
  private val openedLanguages = Channel<String>(Channel.UNLIMITED)

  @Volatile
  private var parts: Parts? = null
  @Volatile
  private var documents: DocumentLink? = null

  /** The groups of calls. They need the connection, so they start with it. */
  private inner class Parts(val connection: ExtensionHostConnection, scope: CoroutineScope) {
    val storage = ExtensionData(extension, data, connection)
    val contextKeys = ContextKeys(storage::setting, listener::contextChanged)
    val messages = HostMessages(project, extension, connection, scope) { uri -> withContext(Dispatchers.EDT) { documents?.showDocument(uri, JsonObject()) } }
    val commands = HostCommands(project, extension, connection, contextKeys, window, ::activateByEvent, messages::open) { openSettings() }
    val webviews = HostWebviews(project, extension, storage, connection, scope, ::activateByEvent, ::openLink, window::showView)
    val quickInputs = HostQuickInputs(project, connection, scope)
    val terminals = HostTerminals(project, connection)
    val workspace = HostWorkspace(project, scope, connection) { documents }
    val groups = listOf(storage, messages, commands, webviews, quickInputs, terminals, workspace, HostFiles())

    private suspend fun openSettings() {
      val file = withContext(Dispatchers.IO) { storage.createSettingsFile() }
      messages.open(fileUri(file))
    }

    private suspend fun openLink(address: String, options: WebviewOptions) {
      val uri = parseUri(address) ?: return
      if (uri.string("scheme") != "command") {
        messages.open(uri, address)
        return
      }
      val id = uri.string("path").orEmpty()
      if (!options.allowsCommand(id)) return
      val arguments = uri.string("query")?.takeIf { it.isNotEmpty() }?.let(JsonParser::parseString)
      try {
        commands.run(id, if (arguments is JsonArray) arguments.toList() else listOfNotNull(arguments))
      }
      catch (e: ExtensionHostException) {
        listener.log("The command $id of a link failed: ${e.message}")
      }
    }
  }

  /** Runs until the extension host exits. */
  suspend fun run() {
    val startTime = System.nanoTime()
    val proxyIds = withContext(Dispatchers.IO) {
      languages.addBuiltIn()
      languages.add(extension.languages)
      ProxyIds.read(hostHome.resolve("out/vs/workbench/api/node/extensionHostProcess.js"))
    }
    val launcherFolder = withContext(Dispatchers.IO) { Files.createTempDirectory("cobalt-exthost") }
    var process: OSProcessHandler? = null
    var currentParts: Parts? = null
    try {
      val channel = HostChannel().use { server ->
        withContext(Dispatchers.IO) {
          val launcher = HostChannel.writeLauncher(launcherFolder)
          // Without the server, the wait for the connection ends at once.
          process = startProcess(launcher, server.environment(hostHome.resolve("out/bootstrap-fork.js")), onExit = server::close)
        }
        withTimeout(CONNECT_TIMEOUT_MS.milliseconds) { runInterruptible(Dispatchers.IO) { server.accept() } }
      }
      coroutineScope {
        val connection = ExtensionHostConnection(channel, proxyIds, this@ExtensionHostSession)
        val partsScope = childScope("Parts of the VS Code extension host")
        val newParts = Parts(connection, partsScope)
        currentParts = newParts
        withContext(Dispatchers.IO) { newParts.storage.open() }
        connection.run(initData(newParts.storage)) {
          // A page of the side bar sends calls as soon as it finds the parts. A call before this moment would break the handshake.
          parts = newParts
          listener.contextChanged()
          startExtension(newParts)
          listener.started(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startTime))
          for (language in openedLanguages) activateByEvent("onLanguage:$language")
        }
        partsScope.cancel()
      }
    }
    finally {
      parts = null
      // The EDT can wait for this session while the project closes, so the session does not wait for the EDT.
      ApplicationManager.getApplication().invokeLater({ closeOnEdt(currentParts) }, ModalityState.any())
      withContext(NonCancellable + Dispatchers.IO) {
        process?.let { if (!it.waitFor(EXIT_TIMEOUT_MS)) it.destroyProcess() }
        NioFiles.deleteRecursively(launcherFolder)
      }
    }
  }

  private fun closeOnEdt(parts: Parts?) {
    documents?.let(Disposer::dispose)
    if (parts == null) return
    parts.webviews.close()
    parts.quickInputs.close()
    parts.terminals.close()
    parts.storage.close()
  }

  val contextKeys: ContextKeys? get() = parts?.contextKeys

  /** Returns `null` until the extension host runs. */
  @RequiresEdt
  fun viewPage(view: ContributedView): WebviewPage? = parts?.webviews?.viewPage(view)

  @RequiresEdt
  fun setViewVisible(viewId: String, isVisible: Boolean) {
    parts?.webviews?.setViewVisible(viewId, isVisible)
  }

  suspend fun runCommand(id: String) {
    val parts = parts ?: throw ExtensionHostException("The extension host does not run")
    parts.commands.run(id)
  }

  fun themeChanged() {
    parts?.connection?.let(::sendTheme)
  }

  private fun startProcess(launcher: Path, channelEnvironment: Map<String, String>, onExit: () -> Unit): OSProcessHandler {
    val node = hostHome.resolve("node").takeIf { Files.isRegularFile(it) } ?: hostHome.resolve("node.exe")
    val commandLine = GeneralCommandLine(node.toString(), launcher.toString(), "--type=extensionHost", "--skipWorkspaceStorageLock")
      .withWorkingDirectory(project.basePath?.let(Path::of) ?: hostHome)
      .withCharset(Charsets.UTF_8)
    val processId = ProcessHandle.current().pid().toString()
    // An inherited variable of another VS Code would connect the host to that window.
    val inherited = commandLine.parentEnvironment.filterKeys { !it.startsWith("VSCODE_") && !it.startsWith("ELECTRON_") && it != "NODE_OPTIONS" }
    commandLine.withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.NONE)
      .withEnvironment(inherited)
      .withEnvironment(environment)
      .withEnvironment(channelEnvironment)
      .withEnvironment("VSCODE_ESM_ENTRYPOINT", "vs/workbench/api/node/extensionHostProcess")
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
        event.text.trim().takeIf { it.isNotEmpty() && outputType != ProcessOutputType.SYSTEM }?.let(listener::log)
      }

      override fun processTerminated(event: ProcessEvent) {
        listener.log(CobaltVsCodeBundle.message("vscode.status.exited", event.exitCode))
        onExit()
      }
    })
    handler.startNotify()
    return handler
  }

  private suspend fun startExtension(parts: Parts) {
    val connection = parts.connection
    connection.notify("ExtHostConfiguration", "\$initializeConfiguration", parts.storage.configuration())
    connection.notify("ExtHostWorkspace", "\$initializeWorkspace", workspace(parts.storage, withFolders = true) ?: JsonNull.INSTANCE, JsonPrimitive(true))
    val noTelemetry = JsonObject().apply {
      addProperty("usage", false)
      addProperty("error", false)
    }
    connection.notify("ExtHostTelemetry", "\$initializeTelemetryLevel", JsonPrimitive(0), JsonPrimitive(false), noTelemetry)
    connection.notify("ExtHostFileSystemInfo", "\$acceptProviderInfos", fileUri("/"), JsonPrimitive(DISK_CAPABILITIES))
    sendTheme(connection)
    parts.terminals.sendDefaultShell()
    val documents = DocumentLink(project, connection) { languages.languageOf(it.name) }
    this.documents = documents
    documents.languageListener = { openedLanguages.trySend(it) }
    withContext(Dispatchers.EDT) {
      documents.start()
      parts.workspace.start()
    }
    val noChange = JsonObject().apply {
      addProperty("versionId", 1)
      for (key in listOf("toRemove", "toAdd", "myToRemove", "myToAdd")) add(key, JsonArray())
      add("addActivationEvents", JsonObject())
    }
    connection.call("ExtHostExtensionService", "\$startExtensionHost", noChange)
    activateByEvent("*")
    val foundFiles = extension.activationEvents().filter { it.startsWith(CONTAINS_FILE) }
      .filter { parts.workspace.hasFile(it.removePrefix(CONTAINS_FILE)) }
    foundFiles.forEach { activateByEvent(it) }
    activateByEvent("onStartupFinished")
  }

  private fun sendTheme(connection: ExtensionHostConnection) =
    connection.notify("ExtHostTheming", "\$onColorThemeChange", JsonPrimitive(if (JBColor.isBright()) "light" else "dark"))

  private suspend fun activateByEvent(event: String) {
    val connection = parts?.connection ?: throw ExtensionHostException("The extension host does not run")
    connection.call("ExtHostExtensionService", "\$activateByEvent", JsonPrimitive(event), JsonPrimitive(NORMAL_ACTIVATION))
  }

  override suspend fun handle(proxy: String, method: String, arguments: List<RpcValue>): RpcValue {
    val call = HostCall(proxy, method, arguments)
    for (group in parts?.groups.orEmpty()) group.handle(call)?.let { return it }
    when (call.name) {
      "MainThreadTextEditors.\$tryApplyEdits" -> {
        val edits = call.json(2).objects().map(::textEdit)
        return edit { it.applyEditorEdits(call.text(0), call.number(1), edits) }
      }
      "MainThreadBulkEdits.\$tryApplyWorkspaceEdit" -> {
        val edits = workspaceEdits(call.objectAt(0))
        withContext(Dispatchers.IO) { edits.filterIsInstance<HostDocumentEdit>().distinctBy { it.uri.string("path") }.forEach { readFromDisk(it.uri) } }
        return edit { it.applyWorkspaceEdits(edits) }.also { withContext(Dispatchers.IO) { finishWrites() } }
      }
      "MainThreadExtensionService.\$getExtension" ->
        return if (call.text(0).equals(extension.id, ignoreCase = true)) RpcValue.Json(extension.toJson()) else RpcValue.Undefined
      "MainThreadExtensionService.\$onDidActivateExtension" -> listener.started((1..3).sumOf { call.json(it).asLong })
      "MainThreadExtensionService.\$onExtensionActivationError" -> {
        val reason = call.objectAt(1).string("message") ?: call.json(1).toString()
        LOG.warn("Cannot activate ${extension.id}: ${call.json(1)}")
        listener.activationFailed(reason)
      }
      "MainThreadExtensionService.\$onExtensionRuntimeError" -> listener.log("[error] ${call.objectAt(1).string("message") ?: call.json(1)}")
      "MainThreadErrors.\$onUnexpectedError" -> listener.log("[error] ${call.objectAt(0).string("message") ?: call.json(0)}")
      "MainThreadConsole.\$logExtensionHostMessage" -> listener.log(consoleText(call.objectAt(0)))
      "MainThreadOutputService.\$register" -> return RpcValue.Json(JsonPrimitive("${call.text(3)}.${call.text(0)}"))
      "MainThreadLogger.\$log" -> Unit
      in EMPTY_LIST_CALLS -> return RpcValue.Json(JsonArray())
      else -> if (unsupportedCalls.add(call.name)) LOG.info("Cobalt does not support the call ${call.name} of VS Code yet")
    }
    return RpcValue.Undefined
  }

  /** The arguments are a JSON list as text. */
  private fun consoleText(message: JsonObject): String {
    val arguments = message.string("arguments").orEmpty()
    val parts = try {
      (JsonParser.parseString(arguments) as? JsonArray)?.map { if (it.isJsonPrimitive) it.asString else it.toString() }
    }
    catch (_: JsonParseException) {
      null
    }
    return "[${message.string("severity") ?: "log"}] ${parts?.joinToString(" ") ?: arguments}"
  }

  private suspend fun edit(action: (DocumentLink) -> Boolean): RpcValue {
    val documents = documents ?: return RpcValue.Json(JsonPrimitive(false))
    return RpcValue.Json(JsonPrimitive(withContext(Dispatchers.EDT) { action(documents) }))
  }

  private fun workspaceEdits(workspaceEdit: JsonObject): List<HostEdit> = workspaceEdit.objects("edits").map { edit ->
    if (edit.has("oldResource") || edit.has("newResource")) return@map fileEdit(edit)
    val textEdit = edit.objectAt("textEdit")
    if (textEdit == null || textEdit.get("insertAsSnippet")?.asBoolean == true) {
      throw ExtensionHostException("Cobalt does not support notebook and snippet edits of an extension yet")
    }
    HostDocumentEdit(edit.getAsJsonObject("resource"), edit.get("versionId")?.takeIf { it.isJsonPrimitive }?.asInt, listOf(textEdit(textEdit)))
  }

  private fun fileEdit(edit: JsonObject): HostFileEdit {
    val options = edit.objectAt("options") ?: JsonObject()
    val contents = options.objectAt("contents")
    if (contents != null && contents.string("type") != "base64") throw ExtensionHostException("Cobalt does not support files from a drag and drop of an extension yet")
    fun flag(name: String) = options.get(name)?.takeIf { it.isJsonPrimitive }?.asBoolean == true
    return HostFileEdit(edit.objectAt("oldResource")?.let(::pathOf), edit.objectAt("newResource")?.let(::pathOf), contents?.string("value")?.let(Base64.getDecoder()::decode),
                        overwrites = flag("overwrite"), ignoresExisting = flag("ignoreIfExists"), ignoresMissing = flag("ignoreIfNotExists"), isRecursive = flag("recursive"))
  }

  /** The text is `null` when the edit deletes the range. */
  private fun textEdit(edit: JsonObject): HostTextEdit {
    val range = edit.getAsJsonObject("range")
    return HostTextEdit(range.get("startLineNumber").asInt, range.get("startColumn").asInt, range.get("endLineNumber").asInt, range.get("endColumn").asInt, edit.string("text").orEmpty())
  }

  private fun workspace(storage: ExtensionData, withFolders: Boolean): JsonObject? {
    val folder = project.guessProjectDir() ?: return null
    return JsonObject().apply {
      addProperty("id", storage.workspaceId)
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

  private fun initData(storage: ExtensionData): JsonObject = JsonObject().apply {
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
      add("globalStorageHome", fileUri(storage.globalStorageHome))
      add("workspaceStorageHome", fileUri(storage.workspaceStorageHome))
      add("extensionLogLevel", JsonArray())
    })
    add("workspace", workspace(storage, withFolders = false) ?: JsonNull.INSTANCE)
    add("extensions", JsonObject().apply {
      addProperty("versionId", 1)
      add("allExtensions", jsonArray(listOf(extension.toJson())))
      add("activationEvents", JsonObject().apply { add(extension.id.lowercase(), jsonArray(extension.activationEvents().map(::JsonPrimitive))) })
      add("myExtensions", jsonArray(listOf(extension.identifier())))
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
    add("logsLocation", fileUri(storage.logsFolder))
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
