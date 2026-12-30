package dev.cobalt.vscode.host

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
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
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import com.intellij.util.concurrency.AppExecutorUtil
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

private val LOG = logger<VsCodeHostRunner>()

/**
 * Spawns Bun (preferred, matching rscode) or Node as a child process running
 * resources/host/cobalt-host.js and bridges JSON-RPC lines to Cobalt IDE.
 */
class VsCodeHostRunner(
  private val project: Project,
  private val onLog: (String) -> Unit,
  private val onWebviewHtml: (viewId: String, html: String) -> Unit,
  private val onWebviewPostMessage: (viewId: String, messageJson: String) -> Unit,
) : Disposable {
  @Volatile
  private var activeHandler: OSProcessHandler? = null
  @Volatile
  private var writer: BufferedWriter? = null
  @Volatile
  private var webviewServer: VsCodeWebviewServer? = null
  private val stdoutBuffer = StringBuilder()

  /** One thread at a time, so the extension gets the messages in the order that the webview sent them. */
  private val sendExecutor = AppExecutorUtil.createBoundedApplicationPoolExecutor("Cobalt VS Code Host Sender", 1)

  fun findRuntime(): String? {
    val explicit = System.getProperty("cobalt.vscode.runtime.path")
    if (!explicit.isNullOrBlank()) return explicit
    return PathEnvironmentVariableUtil.findFirst("bun")?.toString()
      ?: PathEnvironmentVariableUtil.findFirst("node")?.toString()
  }

  fun start(ext: InstalledVsCodeExtension) {
    stop()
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

    val handler = OSProcessHandler(cmd)
    activeHandler = handler
    writer = BufferedWriter(OutputStreamWriter(handler.process.outputStream, StandardCharsets.UTF_8))
    stdoutBuffer.setLength(0)

    handler.addProcessListener(object : ProcessAdapter() {
      override fun onTextAvailable(event: ProcessEvent, outputType: Key<*>) {
        if (activeHandler !== handler) return
        val chunk = event.text ?: return
        if (!ProcessOutputType.isStdout(outputType)) {
          chunk.trim().takeIf { it.isNotEmpty() }?.let(onLog)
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
        onLog("Host exited with code ${event.exitCode}")
      }
    })
    handler.startNotify()
    onLog(CobaltVsCodeBundle.message("vscode.status.running", ext.displayName, Path.of(runtime).fileName.toString()))
  }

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

  fun stop() {
    runCatching { writer?.close() }
    writer = null
    activeHandler?.destroyProcess()
    activeHandler = null
    runCatching { webviewServer?.close() }
    webviewServer = null
  }

  override fun dispose() = stop()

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
    val type = message?.string("type") ?: run { onLog(line); return }
    when (type) {
      "log" -> onLog("[${message.string("level") ?: "info"}] ${message.string("text").orEmpty()}")
      "notify" -> {
        val text = message.string("text").orEmpty()
        val level = when (message.string("level")) {
          "error" -> NotificationType.ERROR
          "warn" -> NotificationType.WARNING
          else -> NotificationType.INFORMATION
        }
        NotificationGroupManager.getInstance()
          .getNotificationGroup("Cobalt VS Code Host")
          ?.createNotification(CobaltVsCodeBundle.message("vscode.notification.title"), text, level)
          ?.notify(project)
      }
      "webviewHtml" -> {
        val viewId = message.string("viewId") ?: return
        val html = message.string("html").orEmpty()
        onWebviewHtml(viewId, html)
      }
      "webviewPostMessage" -> {
        val viewId = message.string("viewId") ?: return
        message.get("message")?.let { onWebviewPostMessage(viewId, it.toString()) }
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
      else -> onLog(line)
    }
  }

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
    val stream = javaClass.classLoader.getResourceAsStream("host/cobalt-host.js")
      ?: error("Missing bundled host/cobalt-host.js resource")
    stream.use { Files.copy(it, script, java.nio.file.StandardCopyOption.REPLACE_EXISTING) }
    return script
  }
}
