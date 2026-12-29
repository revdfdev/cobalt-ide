package dev.cobalt.ai

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.content.ContentFactory
import com.intellij.util.ui.JBUI
import org.jetbrains.plugins.terminal.TerminalToolWindowManager
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.Font
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.io.BufferedReader
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicReference
import javax.swing.JButton
import javax.swing.JPanel
import javax.swing.JTextArea
import javax.swing.SwingUtilities

private val ANSI_REGEX = Regex("\u001B\\[[;?0-9]*[ -/]*[@-~]")
private const val MAX_OUTPUT_CHARS = 200_000

class CobaltAiToolWindowFactory : ToolWindowFactory, DumbAware {
  override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
    val contentFactory = ContentFactory.getInstance()

    val claudePanel = CobaltAgentPanel(
      project = project,
      agentName = CobaltAiBundle.message("ai.tab.claude"),
      binaryName = "claude",
      overrideProperty = "cobalt.ai.claude.path",
      argsBuilder = { prompt -> listOf("-p", prompt) },
    )
    val antigravityPanel = CobaltAgentPanel(
      project = project,
      agentName = CobaltAiBundle.message("ai.tab.antigravity"),
      binaryName = "agy",
      overrideProperty = "cobalt.ai.agy.path",
      argsBuilder = { prompt -> listOf("-p", prompt) },
    )

    val codexPanel = CobaltAgentPanel(
      project = project,
      agentName = CobaltAiBundle.message("ai.tab.codex"),
      binaryName = "codex",
      overrideProperty = "cobalt.ai.codex.path",
      argsBuilder = { prompt -> listOf("exec", prompt) },
    )

    val claudeContent = contentFactory.createContent(claudePanel, CobaltAiBundle.message("ai.tab.claude"), false)
    Disposer.register(claudeContent, claudePanel)
    toolWindow.contentManager.addContent(claudeContent)

    val agyContent = contentFactory.createContent(antigravityPanel, CobaltAiBundle.message("ai.tab.antigravity"), false)
    Disposer.register(agyContent, antigravityPanel)
    toolWindow.contentManager.addContent(agyContent)

    val codexContent = contentFactory.createContent(codexPanel, CobaltAiBundle.message("ai.tab.codex"), false)
    Disposer.register(codexContent, codexPanel)
    toolWindow.contentManager.addContent(codexContent)
  }
}

/** Remembers a stop request, because the user can press Stop before the process exists. */
private class AgentRun {
  private var process: Process? = null
  private var isStopped = false

  @Synchronized
  fun attach(process: Process) {
    this.process = process
    if (isStopped) process.destroyForcibly()
  }

  @Synchronized
  fun stop() {
    isStopped = true
    process?.destroyForcibly()
  }
}

private class CobaltAgentPanel(
  private val project: Project,
  private val agentName: String,
  private val binaryName: String,
  private val overrideProperty: String,
  private val argsBuilder: (String) -> List<String>,
) : JPanel(BorderLayout()), Disposable {

  private val statusLabel = JBLabel()
  private val outputArea = JTextArea().apply {
    isEditable = false
    lineWrap = true
    wrapStyleWord = true
    font = Font(Font.MONOSPACED, Font.PLAIN, 12)
    margin = JBUI.insets(8)
  }
  private val promptArea = JTextArea(3, 30).apply {
    lineWrap = true
    wrapStyleWord = true
    toolTipText = CobaltAiBundle.message("ai.prompt.tooltip")
    margin = JBUI.insets(6)
  }
  private val terminalButton = JButton(CobaltAiBundle.message("ai.button.terminal"))
  private val sendButton = JButton(CobaltAiBundle.message("ai.button.send"))
  private val stopButton = JButton(CobaltAiBundle.message("ai.button.stop")).apply { isEnabled = false }
  private val clearButton = JButton(CobaltAiBundle.message("ai.button.clear"))
  private val activeRun = AtomicReference<AgentRun?>(null)

  init {
    val header = JPanel(BorderLayout(4, 0)).apply {
      border = JBUI.Borders.empty(6, 8)
      add(statusLabel, BorderLayout.CENTER)
      add(terminalButton, BorderLayout.EAST)
    }

    val controls = JPanel(FlowLayout(FlowLayout.RIGHT, 4, 0)).apply {
      add(clearButton)
      add(stopButton)
      add(sendButton)
    }

    val inputPanel = JPanel(BorderLayout(0, 4)).apply {
      border = JBUI.Borders.empty(6, 8)
      add(JBScrollPane(promptArea), BorderLayout.CENTER)
      add(controls, BorderLayout.SOUTH)
    }

    add(header, BorderLayout.NORTH)
    add(JBScrollPane(outputArea), BorderLayout.CENTER)
    add(inputPanel, BorderLayout.SOUTH)

    terminalButton.addActionListener { openInteractiveTerminal() }
    sendButton.addActionListener { sendPrompt() }
    stopButton.addActionListener { stopProcess() }
    clearButton.addActionListener { outputArea.text = "" }

    promptArea.addKeyListener(object : KeyAdapter() {
      override fun keyPressed(e: KeyEvent) {
        if (e.keyCode == KeyEvent.VK_ENTER && e.isControlDown) {
          e.consume()
          sendPrompt()
        }
      }
    })

    refreshStatus()
  }

  private fun findBinary(): String? {
    val explicit = System.getProperty(overrideProperty)
    if (!explicit.isNullOrBlank()) return explicit
    return PathEnvironmentVariableUtil.findFirst(binaryName)?.toString()
  }

  private fun refreshStatus() {
    val binary = findBinary()
    statusLabel.text = if (binary != null) {
      CobaltAiBundle.message("ai.status.found", binary)
    } else {
      CobaltAiBundle.message("ai.status.missing", binaryName, overrideProperty)
    }
  }

  private fun sendPrompt() {
    val prompt = promptArea.text.trim()
    if (prompt.isEmpty() || activeRun.get() != null) return

    val binary = findBinary()
    if (binary == null) {
      appendText("\n[${CobaltAiBundle.message("ai.status.missing", binaryName, overrideProperty)}]\n")
      refreshStatus()
      return
    }

    val run = AgentRun()
    activeRun.set(run)
    promptArea.text = ""
    appendText("\n> $prompt\n\n")
    setRunning(true)

    val workDir = project.basePath
    val cmd = GeneralCommandLine(binary)
      .withParameters(argsBuilder(prompt))
      .withCharset(StandardCharsets.UTF_8)
      .withRedirectErrorStream(true)
    if (!workDir.isNullOrBlank()) {
      cmd.withWorkDirectory(workDir)
    }

    ApplicationManager.getApplication().executeOnPooledThread {
      try {
        val process = cmd.createProcess()
        run.attach(process)
        BufferedReader(InputStreamReader(process.inputStream, StandardCharsets.UTF_8)).use { reader ->
          var line: String?
          while (reader.readLine().also { line = it } != null) {
            if (activeRun.get() === run) appendText(ANSI_REGEX.replace(line ?: "", "") + "\n")
          }
        }
        val exitCode = process.waitFor()
        if (exitCode != 0 && activeRun.get() === run) {
          appendText("\n[$agentName exited with code $exitCode]\n")
        }
      } catch (e: Exception) {
        if (activeRun.get() === run) appendText("\n[$agentName error: ${e.message ?: e.javaClass.simpleName}]\n")
      } finally {
        SwingUtilities.invokeLater {
          if (activeRun.compareAndSet(run, null)) setRunning(false)
        }
      }
    }
  }

  private fun stopProcess() {
    activeRun.getAndSet(null)?.stop()
    setRunning(false)
    appendText("\n[$agentName stopped]\n")
  }

  private fun setRunning(running: Boolean) {
    sendButton.isEnabled = !running
    stopButton.isEnabled = running
    if (running) {
      statusLabel.text = CobaltAiBundle.message("ai.status.running")
    } else {
      refreshStatus()
    }
  }

  private fun openInteractiveTerminal() {
    val binary = findBinary()
    if (binary == null) {
      appendText("\n[${CobaltAiBundle.message("ai.status.missing", binaryName, overrideProperty)}]\n")
      refreshStatus()
      return
    }
    val command = if (!binary.any { it.isWhitespace() }) binary
    else if (SystemInfo.isWindows) "\"${binary.replace("\"", "\\\"")}\""
    else "'${binary.replace("'", "'\"'\"'")}'"
    val widget = TerminalToolWindowManager.getInstance(project)
      .createShellWidget(project.basePath, agentName, true, false)
    widget.sendCommandToExecute(command)
  }

  private fun appendText(text: String) {
    SwingUtilities.invokeLater {
      outputArea.append(text)
      val len = outputArea.document.length
      if (len > MAX_OUTPUT_CHARS) {
        runCatching { outputArea.document.remove(0, len - MAX_OUTPUT_CHARS) }
      }
      outputArea.caretPosition = outputArea.document.length
    }
  }

  override fun dispose() {
    activeRun.getAndSet(null)?.stop()
  }
}
