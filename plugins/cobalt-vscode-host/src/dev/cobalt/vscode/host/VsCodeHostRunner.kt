package dev.cobalt.vscode.host

import com.intellij.credentialStore.CredentialAttributes
import com.intellij.credentialStore.Credentials
import com.intellij.credentialStore.generateServiceName
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.execution.process.OSProcessHandler
import com.intellij.execution.process.ProcessAdapter
import com.intellij.execution.process.ProcessEvent
import com.intellij.ide.BrowserUtil
import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Key
import dev.cobalt.vscode.CobaltVsCodeBundle
import dev.cobalt.vscode.store.InstalledVsCodeExtension
import org.jetbrains.plugins.terminal.TerminalToolWindowManager
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.BufferedWriter
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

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

  fun sendWebviewMessage(viewId: String, messageJson: String) {
    sendRaw("""{"type":"webviewMessage","viewId":${jsonString(viewId)},"message":$messageJson}""")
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
    ApplicationManager.getApplication().executeOnPooledThread {
      runCatching {
        synchronized(w) {
          w.write(jsonLine)
          w.write("\n")
          w.flush()
        }
      }
    }
  }

  private fun handleLine(extId: String, line: String) {
    if (!line.startsWith('{')) {
      onLog(line)
      return
    }
    val type = extractJsonString(line, "type") ?: run { onLog(line); return }
    when (type) {
      "log" -> onLog("[${extractJsonString(line, "level") ?: "info"}] ${extractJsonString(line, "text").orEmpty()}")
      "notify" -> {
        val text = extractJsonString(line, "text").orEmpty()
        val level = when (extractJsonString(line, "level")) {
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
        val viewId = extractJsonString(line, "viewId") ?: return
        val html = extractJsonString(line, "html").orEmpty()
        onWebviewHtml(viewId, html)
      }
      "webviewPostMessage" -> {
        val viewId = extractJsonString(line, "viewId") ?: return
        val marker = """"message":"""
        val idx = line.indexOf(marker)
        if (idx >= 0) {
          val msgJson = line.substring(idx + marker.length).trimEnd().removeSuffix("}")
          onWebviewPostMessage(viewId, msgJson)
        }
      }
      "terminalSendText" -> {
        val name = extractJsonString(line, "name") ?: "VS Code Host"
        val text = extractJsonString(line, "text") ?: return
        ApplicationManager.getApplication().invokeLater {
          val widget = TerminalToolWindowManager.getInstance(project)
            .createShellWidget(project.basePath, name, true, false)
          widget.sendCommandToExecute(text)
        }
      }
      "openExternal" -> extractJsonString(line, "url")?.let { BrowserUtil.browse(it) }
      "clipboardWrite" -> extractJsonString(line, "text")?.let { text ->
        Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
      }
      "secretStore" -> {
        val k = extractJsonString(line, "key") ?: return
        val v = extractJsonString(line, "value") ?: return
        PasswordSafe.instance.set(secretAttrs(extId, k), Credentials("vscode", v))
      }
      "secretDelete" -> {
        val k = extractJsonString(line, "key") ?: return
        PasswordSafe.instance.set(secretAttrs(extId, k), null)
      }
      else -> onLog(line)
    }
  }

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

  private fun jsonString(value: String): String = buildString(value.length + 2) {
    append('"')
    for (ch in value) when (ch) {
      '\\' -> append("\\\\")
      '"' -> append("\\\"")
      '\n' -> append("\\n")
      '\r' -> append("\\r")
      '\t' -> append("\\t")
      else -> append(ch)
    }
    append('"')
  }

  private fun extractJsonString(json: String, key: String): String? {
    val m = Regex(""""$key"\s*:\s*"((?:\\.|[^"\\])*)"""").find(json) ?: return null
    val raw = m.groupValues[1]
    val sb = StringBuilder(raw.length)
    var i = 0
    while (i < raw.length) {
      val ch = raw[i++]
      if (ch == '\\' && i < raw.length) {
        when (val esc = raw[i++]) {
          '\\' -> sb.append('\\')
          '"' -> sb.append('"')
          'n' -> sb.append('\n')
          'r' -> sb.append('\r')
          't' -> sb.append('\t')
          'u' -> if (i + 4 <= raw.length) { sb.append(raw.substring(i, i + 4).toInt(16).toChar()); i += 4 }
          else -> sb.append(esc)
        }
      } else {
        sb.append(ch)
      }
    }
    return sb.toString()
  }
}
