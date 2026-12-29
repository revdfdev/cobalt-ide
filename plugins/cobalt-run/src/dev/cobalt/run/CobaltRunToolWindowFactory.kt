package dev.cobalt.run

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.OSProcessHandler
import com.intellij.execution.process.ProcessAdapter
import com.intellij.execution.process.ProcessEvent
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.Key
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.ui.content.ContentFactory
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.nio.charset.StandardCharsets
import javax.swing.DefaultComboBoxModel
import javax.swing.JButton
import javax.swing.JPanel
import javax.swing.JToggleButton
import javax.swing.SwingUtilities
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener

private const val MAX_OUTPUT_CHARS = 200_000

class CobaltRunToolWindowFactory : ToolWindowFactory, DumbAware {
  override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
    val panel = CobaltRunPanel(project)
    val content = ContentFactory.getInstance().createContent(panel, "", false)
    Disposer.register(content, panel)
    toolWindow.contentManager.addContent(content)
  }
}

/** Remembers a stop request, because the user can press Stop before the process exists. */
private class RunSession {
  private var handler: OSProcessHandler? = null
  private var isStopped = false

  @Synchronized
  fun attach(handler: OSProcessHandler) {
    this.handler = handler
    if (isStopped) handler.destroyProcess()
  }

  @Synchronized
  fun stop() {
    isStopped = true
    handler?.destroyProcess()
  }
}

private class CobaltRunPanel(private val project: Project) : JBPanel<CobaltRunPanel>(BorderLayout(0, 6)), Disposable {
  private val dirModel = DefaultComboBoxModel<String>()
  private val dirBox = ComboBox(dirModel)
  private val actionModel = DefaultComboBoxModel<DetectedRunAction>()
  private val actionBox = ComboBox(actionModel)
  private val previewField = JBTextField().apply {
    isEditable = false
    font = Font(Font.MONOSPACED, Font.PLAIN, UIUtil.getLabelFont().size)
  }
  private val hintLabel = JBLabel().apply { foreground = JBColor.ORANGE.darker() }
  private val extraArgsField = JBTextField("", 30)
  private val envArea = JBTextArea(3, 30).apply {
    font = Font(Font.MONOSPACED, Font.PLAIN, UIUtil.getLabelFont().size)
  }
  private val outputArea = JBTextArea().apply {
    isEditable = false
    lineWrap = true
    font = Font(Font.MONOSPACED, Font.PLAIN, UIUtil.getLabelFont().size)
  }
  private val advancedPanel = JPanel(GridBagLayout()).apply { isVisible = false }
  private val runButton = JButton(CobaltRunBundle.message("run.toolwindow.run"))
  private val stopButton = JButton(CobaltRunBundle.message("run.toolwindow.stop")).apply { isEnabled = false }

  @Volatile
  private var activeSession: RunSession? = null

  init {
    border = JBUI.Borders.empty(6)

    // Field 1: Action, Field 2: Preview, Field 3: Working directory, Field 4: Collapsed Args / Env
    val form = JPanel(GridBagLayout())
    var row = 0
    fun addRow(labelKey: String, comp: java.awt.Component) {
      form.add(
        JBLabel(CobaltRunBundle.message(labelKey)),
        GridBagConstraints().apply {
          gridx = 0; gridy = row; anchor = GridBagConstraints.WEST; insets = JBUI.insets(2, 0, 2, 8)
        },
      )
      form.add(
        comp,
        GridBagConstraints().apply {
          gridx = 1; gridy = row; fill = GridBagConstraints.HORIZONTAL; weightx = 1.0; insets = JBUI.insets(2, 0)
        },
      )
      row++
    }

    val actionRow = JBPanel<JBPanel<*>>(BorderLayout(4, 0)).apply {
      add(actionBox, BorderLayout.CENTER)
      add(JButton(CobaltRunBundle.message("run.toolwindow.refresh")).apply { addActionListener { refreshDirs() } }, BorderLayout.EAST)
    }
    addRow("run.toolwindow.action", actionRow)
    addRow("run.toolwindow.preview", previewField)
    addRow("run.toolwindow.workdir", dirBox)

    advancedPanel.add(
      JBLabel(CobaltRunBundle.message("run.toolwindow.args")),
      GridBagConstraints().apply { gridx = 0; gridy = 0; anchor = GridBagConstraints.WEST; insets = JBUI.insets(2, 0, 2, 8) },
    )
    advancedPanel.add(
      extraArgsField,
      GridBagConstraints().apply { gridx = 1; gridy = 0; fill = GridBagConstraints.HORIZONTAL; weightx = 1.0; insets = JBUI.insets(2, 0) },
    )
    advancedPanel.add(
      JBLabel(CobaltRunBundle.message("run.toolwindow.env")),
      GridBagConstraints().apply { gridx = 0; gridy = 1; anchor = GridBagConstraints.NORTHWEST; insets = JBUI.insets(2, 0, 2, 8) },
    )
    advancedPanel.add(
      JBScrollPane(envArea),
      GridBagConstraints().apply { gridx = 1; gridy = 1; fill = GridBagConstraints.HORIZONTAL; weightx = 1.0; insets = JBUI.insets(2, 0) },
    )

    val toggleAdvanced = JToggleButton(CobaltRunBundle.message("run.toolwindow.advanced")).apply {
      addActionListener {
        advancedPanel.isVisible = isSelected
        revalidate()
        repaint()
      }
    }
    val buttons = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 4, 0)).apply {
      add(runButton)
      add(stopButton)
      add(JButton(CobaltRunBundle.message("run.toolwindow.clear")).apply { addActionListener { outputArea.text = "" } })
      add(toggleAdvanced)
    }

    val topPanel = JBPanel<JBPanel<*>>(BorderLayout(0, 4)).apply {
      add(form, BorderLayout.NORTH)
      add(advancedPanel, BorderLayout.CENTER)
      add(JBPanel<JBPanel<*>>(BorderLayout(0, 2)).apply {
        add(buttons, BorderLayout.NORTH)
        add(hintLabel, BorderLayout.SOUTH)
      }, BorderLayout.SOUTH)
    }

    add(topPanel, BorderLayout.NORTH)
    add(JBScrollPane(outputArea), BorderLayout.CENTER)

    dirBox.addActionListener { refreshActions() }
    actionBox.addActionListener { updatePreview() }
    extraArgsField.document.addDocumentListener(object : DocumentListener {
      override fun insertUpdate(e: DocumentEvent?) = updatePreview()
      override fun removeUpdate(e: DocumentEvent?) = updatePreview()
      override fun changedUpdate(e: DocumentEvent?) = updatePreview()
    })
    runButton.addActionListener { runSelected() }
    stopButton.addActionListener { stopProcess() }

    refreshDirs()
  }

  private fun refreshDirs() {
    val prev = dirBox.selectedItem as? String
    dirModel.removeAllElements()
    val dirs = CobaltProjectDetector.workspaceDirs(project)
    dirs.forEach(dirModel::addElement)
    if (prev != null && prev in dirs) {
      dirBox.selectedItem = prev
    }
    refreshActions()
  }

  private fun refreshActions() {
    actionModel.removeAllElements()
    val dir = dirBox.selectedItem as? String ?: return
    val actions = CobaltProjectDetector.detectActions(dir)
    actions.forEach(actionModel::addElement)
    updatePreview()
  }

  private fun updatePreview() {
    val action = actionBox.selectedItem as? DetectedRunAction
    if (action == null) {
      previewField.text = ""
      hintLabel.text = CobaltRunBundle.message("run.toolwindow.no.actions")
      runButton.isEnabled = false
      return
    }
    val extra = parseExtraArgs(extraArgsField.text)
    previewField.text = (listOf(action.binary) + action.args + extra).joinToString(" ")
    val found = CobaltProjectDetector.findBinary(action.binary)
    if (found == null) {
      hintLabel.text = CobaltRunBundle.message("run.toolwindow.tool.missing", action.binary, action.installHint)
    } else {
      hintLabel.text = ""
    }
    runButton.isEnabled = activeSession == null
  }

  private fun runSelected() {
    val action = actionBox.selectedItem as? DetectedRunAction ?: return
    val dir = dirBox.selectedItem as? String ?: return
    val binary = CobaltProjectDetector.findBinary(action.binary) ?: action.binary
    val extra = parseExtraArgs(extraArgsField.text)
    val cmd = GeneralCommandLine(binary)
      .withParameters(action.args + extra)
      .withWorkDirectory(dir)
      .withCharset(StandardCharsets.UTF_8)
    for (line in envArea.text.lines()) {
      val trimmed = line.trim()
      val eq = trimmed.indexOf('=')
      if (eq > 0) {
        cmd.withEnvironment(trimmed.substring(0, eq).trim(), trimmed.substring(eq + 1))
      }
    }

    val session = RunSession()
    activeSession = session
    outputArea.text = "$ ${previewField.text}\n"
    runButton.isEnabled = false
    stopButton.isEnabled = true

    ApplicationManager.getApplication().executeOnPooledThread {
      try {
        val handler = OSProcessHandler(cmd)
        handler.addProcessListener(object : ProcessAdapter() {
          override fun onTextAvailable(event: ProcessEvent, outputType: Key<*>) {
            SwingUtilities.invokeLater {
              if (activeSession !== session) return@invokeLater
              outputArea.append(event.text)
              val len = outputArea.document.length
              if (len > MAX_OUTPUT_CHARS) {
                runCatching { outputArea.document.remove(0, len - MAX_OUTPUT_CHARS) }
              }
              outputArea.caretPosition = outputArea.document.length
            }
          }

          override fun processTerminated(event: ProcessEvent) {
            SwingUtilities.invokeLater {
              if (activeSession !== session) return@invokeLater
              activeSession = null
              runButton.isEnabled = true
              stopButton.isEnabled = false
              outputArea.append("\n${CobaltRunBundle.message("run.toolwindow.exit", event.exitCode)}\n")
            }
          }
        })
        handler.startNotify()
        session.attach(handler)
      } catch (ex: Exception) {
        SwingUtilities.invokeLater {
          if (activeSession !== session) return@invokeLater
          activeSession = null
          runButton.isEnabled = true
          stopButton.isEnabled = false
          outputArea.append("\n${CobaltRunBundle.message("run.toolwindow.failed", ex.message ?: ex.javaClass.simpleName)}\n")
        }
      }
    }
  }

  override fun dispose() {
    activeSession?.stop()
    activeSession = null
  }

  private fun stopProcess() {
    activeSession?.stop()
    activeSession = null
    runButton.isEnabled = true
    stopButton.isEnabled = false
    outputArea.append("\n${CobaltRunBundle.message("run.toolwindow.stopped")}\n")
  }

  private fun parseExtraArgs(raw: String): List<String> {
    val result = mutableListOf<String>()
    val cur = StringBuilder()
    var quote: Char? = null
    for (ch in raw) {
      when {
        quote != null -> if (ch == quote) quote = null else cur.append(ch)
        ch == '"' || ch == '\'' -> quote = ch
        ch.isWhitespace() -> if (cur.isNotEmpty()) { result.add(cur.toString()); cur.setLength(0) }
        else -> cur.append(ch)
      }
    }
    if (cur.isNotEmpty()) result.add(cur.toString())
    return result
  }
}
