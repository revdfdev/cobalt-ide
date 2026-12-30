package dev.cobalt.vscode.host

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.intellij.CommonBundle
import com.intellij.credentialStore.CredentialAttributes
import com.intellij.credentialStore.Credentials
import com.intellij.credentialStore.generateServiceName
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.execution.process.OSProcessHandler
import com.intellij.execution.process.ProcessAdapter
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessOutputType
import com.intellij.ide.BrowserUtil
import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.JBColor
import com.intellij.util.concurrency.AppExecutorUtil
import dev.cobalt.ai.account.AccountEnvironment
import dev.cobalt.vscode.CobaltVsCodeBundle
import dev.cobalt.vscode.store.InstalledVsCodeExtension
import org.jetbrains.plugins.terminal.TerminalToolWindowManager
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.BufferedWriter
import java.io.IOException
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit

private val LOG = logger<VsCodeHostRunner>()
private const val SHUTDOWN_TIMEOUT_SECONDS = 3L
private const val EXIT_TIMEOUT_MS = 6_000L

/** Several extensions write the same host script. */
private val SCRIPT_LOCK = Any()

/**
 * Spawns Bun (preferred, matching rscode) or Node as a child process running
 * resources/host/cobalt-host.js and bridges JSON-RPC lines to Cobalt IDE.
 */
internal class VsCodeHostRunner(
  private val project: Project,
  private val listener: Listener,
) : Disposable {
  /** The runner calls the listener on a background thread. */
  internal interface Listener {
    fun log(line: String)
    fun activated(extensionId: String, milliseconds: Long)
    fun activationFailed(extensionId: String, reason: String)
    fun exited(exitCode: Int)
    fun webviewHtml(viewId: String, title: String, html: String)
    fun webviewShow(viewId: String)
    fun webviewDispose(viewId: String)
    fun webviewPostMessage(viewId: String, messageJson: String)
  }

  @Volatile
  private var activeHandler: OSProcessHandler? = null
  @Volatile
  private var writer: BufferedWriter? = null
  @Volatile
  private var webviewServer: VsCodeWebviewServer? = null
  private var isDisposed = false
  private val stdoutBuffer = StringBuilder()

  /** One thread at a time, so the extension gets the messages in the order that the webview sent them. */
  private val sendExecutor = AppExecutorUtil.createBoundedApplicationPoolExecutor("Cobalt VS Code Host Sender", 1)

  private fun findRuntime(): String? {
    val explicit = System.getProperty("cobalt.vscode.runtime.path")
    if (!explicit.isNullOrBlank()) return explicit
    return PathEnvironmentVariableUtil.findFirst("bun")?.toString()
      ?: PathEnvironmentVariableUtil.findFirst("node")?.toString()
  }

  @Synchronized
  fun start(ext: InstalledVsCodeExtension) {
    stop()
    if (isDisposed) return
    val runtime = findRuntime() ?: error(CobaltVsCodeBundle.message("vscode.status.runtime.missing"))
    val hostScript = extractHostScript()
    val server = VsCodeWebviewServer(ext.rootDir)
    webviewServer = server
    val cmd = GeneralCommandLine(runtime, hostScript.toString())
      .withWorkDirectory(project.basePath ?: ext.rootDir.toString())
      .withCharset(StandardCharsets.UTF_8)
      .withEnvironment("COBALT_EXT_DIR", ext.rootDir.toString())
      .withEnvironment("COBALT_EXT_MAIN", ext.main)
      .withEnvironment("COBALT_WORKSPACE_ROOT", project.basePath ?: ext.rootDir.toString())
      .withEnvironment("COBALT_WEBVIEW_BASE_URL", server.baseUrl)
      .withEnvironment("COBALT_THEME_KIND", if (JBColor.isBright()) "light" else "dark")
      .withEnvironment(AccountEnvironment.forWindow(project, accountProvider(ext.id)))

    val handler = OSProcessHandler(cmd)
    activeHandler = handler
    writer = BufferedWriter(OutputStreamWriter(handler.process.outputStream, StandardCharsets.UTF_8))
    stdoutBuffer.setLength(0)

    handler.addProcessListener(object : ProcessAdapter() {
      override fun onTextAvailable(event: ProcessEvent, outputType: Key<*>) {
        if (activeHandler !== handler) return
        val chunk = event.text ?: return
        if (!ProcessOutputType.isStdout(outputType)) {
          chunk.trim().takeIf { it.isNotEmpty() }?.let(listener::log)
          return
        }
        synchronized(stdoutBuffer) {
          stdoutBuffer.append(chunk)
          while (true) {
            val nl = stdoutBuffer.indexOf("\n")
            if (nl < 0) break
            val line = stdoutBuffer.substring(0, nl).trim()
            stdoutBuffer.delete(0, nl + 1)
            if (line.isNotEmpty()) handleLine(ext.id, line)
          }
        }
      }

      override fun processTerminated(event: ProcessEvent) {
        if (activeHandler !== handler) return
        activeHandler = null
        writer = null
        listener.exited(event.exitCode)
      }
    })
    handler.startNotify()
    listener.log(CobaltVsCodeBundle.message("vscode.status.running", ext.displayName, Path.of(runtime).fileName.toString()))
  }

  /** Returns `null` if no extension runs. */
  fun publishPage(viewId: String, html: String): String? = webviewServer?.publishPage(viewId, html)

  /** The webview page can run any script, so [messageJson] is untrusted. It must be one JSON value, not raw text. */
  fun sendWebviewMessage(viewId: String, messageJson: String) {
    val message = try {
      JsonParser.parseString(messageJson)
    }
    catch (ex: JsonParseException) {
      LOG.debug("Dropped a webview message that is not JSON", ex)
      return
    }
    val envelope = JsonObject()
    envelope.addProperty("type", "webviewMessage")
    envelope.addProperty("viewId", viewId)
    envelope.add("message", message)
    sendRaw(envelope.toString())
  }

  @Synchronized
  fun stop(waitsForExit: Boolean = false) {
    val handler = activeHandler
    activeHandler = null
    // The host deactivates the extension when its input closes. The extension then stops its own child processes.
    runCatching { writer?.close() }
    writer = null
    if (handler != null) {
      AppExecutorUtil.getAppScheduledExecutorService().schedule({
        if (!handler.isProcessTerminated) handler.destroyProcess()
      }, SHUTDOWN_TIMEOUT_SECONDS, TimeUnit.SECONDS)
      if (waitsForExit && !handler.waitFor(EXIT_TIMEOUT_MS)) LOG.warn("The extension host did not stop in time")
    }
    runCatching { webviewServer?.close() }
    webviewServer = null
  }

  @Synchronized
  override fun dispose() {
    isDisposed = true
    stop()
  }

  private fun sendRaw(jsonLine: String) {
    val w = writer ?: return
    sendExecutor.execute {
      try {
        w.write(jsonLine)
        w.write("\n")
        w.flush()
      }
      catch (ex: IOException) {
        // The host closes its input when it stops.
        LOG.debug(ex)
      }
    }
  }

  private fun handleLine(extId: String, line: String) {
    val message = parseObject(line)
    val type = message?.string("type") ?: run { listener.log(line); return }
    when (type) {
      "log" -> listener.log("[${message.string("level") ?: "info"}] ${message.string("text").orEmpty()}")
      "notify" -> if (message.get("modal")?.asBoolean == true) showDialog(message) else showNotification(message)
      "webviewHtml" -> {
        val viewId = message.string("viewId") ?: return
        listener.webviewHtml(viewId, message.string("title") ?: viewId, message.string("html").orEmpty())
      }
      "webviewShow" -> message.string("viewId")?.let(listener::webviewShow)
      "webviewDispose" -> message.string("viewId")?.let(listener::webviewDispose)
      "activated" -> listener.activated(extId, message.get("milliseconds")?.asLong ?: 0)
      "activationFailed" -> listener.activationFailed(extId, message.string("text").orEmpty())
      "webviewPostMessage" -> {
        val viewId = message.string("viewId") ?: return
        message.get("message")?.let { listener.webviewPostMessage(viewId, it.toString()) }
      }
      "terminalSendText" -> {
        val name = message.string("name") ?: "VS Code Host"
        val text = message.string("text") ?: return
        ApplicationManager.getApplication().invokeLater {
          val widget = TerminalToolWindowManager.getInstance(project)
            .createShellWidget(project.basePath, name, true, false)
          widget.sendCommandToExecute(text)
        }
      }
      "openExternal" -> message.string("url")?.let { BrowserUtil.browse(it) }
      "clipboardWrite" -> message.string("text")?.let { text ->
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
      }
      "secretGet" -> {
        val k = message.string("key") ?: return
        val reply = JsonObject()
        reply.addProperty("type", "secretValue")
        reply.add("id", message.get("id"))
        PasswordSafe.instance.getPassword(secretAttrs(extId, k))?.let { reply.addProperty("value", it) }
        sendRaw(reply.toString())
      }
      "secretStore" -> {
        val k = message.string("key") ?: return
        val v = message.string("value") ?: return
        PasswordSafe.instance.set(secretAttrs(extId, k), Credentials("vscode", v))
      }
      "secretDelete" -> {
        val k = message.string("key") ?: return
        PasswordSafe.instance.set(secretAttrs(extId, k), null)
      }
      else -> listener.log(line)
    }
  }

  private fun showNotification(message: JsonObject) {
    val level = when (message.string("level")) {
      "error" -> NotificationType.ERROR
      "warn" -> NotificationType.WARNING
      else -> NotificationType.INFORMATION
    }
    // A notification shows HTML, but an extension sends plain text.
    val text = StringUtil.escapeXmlEntities(message.string("text").orEmpty())
    val notification = NotificationGroupManager.getInstance()
      .getNotificationGroup("Cobalt VS Code Host")
      .createNotification(CobaltVsCodeBundle.message("vscode.notification.title"), text, level)
    val items = message.items()
    if (items.isNotEmpty()) {
      val answer = answerTo(message)
      items.forEachIndexed { index, item ->
        notification.addAction(NotificationAction.createSimpleExpiring(item) { answer(index) })
      }
      notification.whenExpired { answer(null) }
      notification.isImportant = true
    }
    notification.notify(project)
  }

  private fun showDialog(message: JsonObject) {
    val answer = answerTo(message)
    val items = message.items()
    val hasCloseItem = message.get("hasCloseItem")?.asBoolean == true
    val buttons = when {
      items.isEmpty() -> listOf(CommonBundle.getOkButtonText())
      hasCloseItem -> items
      else -> items + CommonBundle.getCancelButtonText()
    }
    val icon = when (message.string("level")) {
      "error" -> Messages.getErrorIcon()
      "warn" -> Messages.getWarningIcon()
      else -> Messages.getInformationIcon()
    }
    val text = listOfNotNull(message.string("text"), message.string("detail")).joinToString("\n\n")
    ApplicationManager.getApplication().invokeLater({
      val index = Messages.showDialog(project, text, CobaltVsCodeBundle.message("vscode.notification.title"), buttons.toTypedArray(), 0, icon)
      answer(index.takeIf { it in items.indices })
    }, project.disposed)
  }

  /** The host uses only the first answer. An answer for a host that stopped must not reach the next one, because the IDs start again. */
  private fun answerTo(message: JsonObject): (Int?) -> Unit {
    val asker = activeHandler
    return { index ->
      if (activeHandler === asker) {
        val reply = JsonObject()
        reply.addProperty("type", "notifyResult")
        reply.add("id", message.get("id"))
        index?.let { reply.addProperty("index", it) }
        sendRaw(reply.toString())
      }
    }
  }

  private fun JsonObject.items(): List<String> = getAsJsonArray("items")?.map { it.asString }.orEmpty()

  private fun parseObject(line: String): JsonObject? {
    if (!line.startsWith('{')) return null
    return try {
      JsonParser.parseString(line) as? JsonObject
    }
    catch (_: JsonParseException) {
      null
    }
  }

  private fun JsonObject.string(key: String): String? =
    get(key)?.takeIf(JsonElement::isJsonPrimitive)?.asString

  private fun secretAttrs(extId: String, key: String): CredentialAttributes =
    CredentialAttributes(generateServiceName("CobaltVsCodeHost", "$extId:$key"))

  private fun extractHostScript(): Path {
    val dir = Path.of(System.getProperty("user.home"), ".cobalt", "vscode-host")
    Files.createDirectories(dir)
    val script = dir.resolve("cobalt-host.js")
    val content = javaClass.classLoader.getResourceAsStream("host/cobalt-host.js")?.use { it.readAllBytes() }
      ?: error("Missing bundled host/cobalt-host.js resource")
    synchronized(SCRIPT_LOCK) {
      // Another host can read the script at this moment, so it must never see half of the file.
      if (!Files.isRegularFile(script) || !Files.readAllBytes(script).contentEquals(content)) {
        val temporary = Files.createTempFile(dir, "cobalt-host", ".tmp")
        try {
          Files.write(temporary, content)
          Files.move(temporary, script, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }
        finally {
          Files.deleteIfExists(temporary)
        }
      }
    }
    return script
  }
}
