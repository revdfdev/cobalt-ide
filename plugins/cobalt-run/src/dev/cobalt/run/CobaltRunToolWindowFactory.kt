package dev.cobalt.run

import com.intellij.execution.ProgramRunnerUtil
import com.intellij.execution.RunManager
import com.intellij.execution.configuration.EnvironmentVariablesTextFieldWithBrowseButton
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.impl.EditConfigurationsDialog
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.ui.content.ContentFactory
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.Font
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import javax.swing.DefaultComboBoxModel
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JToggleButton
import javax.swing.event.DocumentEvent

class CobaltRunToolWindowFactory : ToolWindowFactory, DumbAware {
  override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
    val scrollPane = JBScrollPane(CobaltRunPanel(project)).apply { border = JBUI.Borders.empty() }
    toolWindow.contentManager.addContent(ContentFactory.getInstance().createContent(scrollPane, "", false))
  }
}

/** Selects a detected action and starts it as a run configuration. The Run tool window shows the output. */
private class CobaltRunPanel(private val project: Project) : JBPanel<CobaltRunPanel>(BorderLayout()) {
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
  private val environmentField = EnvironmentVariablesTextFieldWithBrowseButton()
  private val runButton = JButton(CobaltRunBundle.message("run.toolwindow.run"))
  private var refreshJob: Job? = null

  init {
    border = JBUI.Borders.empty(6)

    val actionRow = JBPanel<JBPanel<*>>(BorderLayout(4, 0)).apply {
      add(actionBox, BorderLayout.CENTER)
      add(JButton(CobaltRunBundle.message("run.toolwindow.refresh")).apply { addActionListener { refreshDirs() } }, BorderLayout.EAST)
    }
    val form = JPanel(GridBagLayout()).apply {
      addField(0, "run.toolwindow.action", actionRow)
      addField(1, "run.toolwindow.preview", previewField)
      addField(2, "run.toolwindow.workdir", dirBox)
    }
    val advancedPanel = JPanel(GridBagLayout()).apply {
      isVisible = false
      addField(0, "run.toolwindow.args", extraArgsField)
      addField(1, "run.toolwindow.env", environmentField)
    }
    val buttons = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 4, 0)).apply {
      add(runButton)
      add(JButton(CobaltRunBundle.message("run.toolwindow.edit")).apply { addActionListener { EditConfigurationsDialog(project).show() } })
      add(JToggleButton(CobaltRunBundle.message("run.toolwindow.advanced")).apply {
        addActionListener { advancedPanel.isVisible = isSelected }
      })
    }

    add(JBPanel<JBPanel<*>>(BorderLayout(0, 4)).apply {
      add(form, BorderLayout.NORTH)
      add(advancedPanel, BorderLayout.CENTER)
      add(JBPanel<JBPanel<*>>(BorderLayout(0, 2)).apply {
        add(buttons, BorderLayout.NORTH)
        add(hintLabel, BorderLayout.SOUTH)
      }, BorderLayout.SOUTH)
    }, BorderLayout.NORTH)

    dirBox.addActionListener { refreshActions() }
    actionBox.addActionListener { updatePreview() }
    extraArgsField.document.addDocumentListener(object : DocumentAdapter() {
      override fun textChanged(e: DocumentEvent) = updatePreview()
    })
    runButton.addActionListener { runSelected() }

    refreshDirs()
  }

  private fun JPanel.addField(row: Int, labelKey: String, field: JComponent) {
    val label = JBLabel(CobaltRunBundle.message(labelKey)).apply { labelFor = field }
    add(label, GridBagConstraints().apply {
      gridx = 0; gridy = row; anchor = GridBagConstraints.WEST; insets = JBUI.insets(2, 0, 2, 8)
    })
    add(field, GridBagConstraints().apply {
      gridx = 1; gridy = row; fill = GridBagConstraints.HORIZONTAL; weightx = 1.0; insets = JBUI.insets(2, 0)
    })
  }

  /** The search reads the disk, so it runs off the EDT. A new search cancels the search before it. */
  private fun refreshDirs() {
    refreshJob?.cancel()
    refreshJob = project.service<CobaltRunScope>().scope.launch {
      val roots = readAction { CobaltProjectDetector.workspaceDirs(project) }
      val dirs = withContext(Dispatchers.IO) { CobaltProjectDetector.findProjectDirs(roots) }
      withContext(Dispatchers.EDT) { showDirs(dirs) }
    }
  }

  private fun showDirs(dirs: List<String>) {
    val prev = dirBox.selectedItem as? String
    dirModel.removeAllElements()
    dirs.forEach(dirModel::addElement)
    if (prev != null && prev in dirs) {
      dirBox.selectedItem = prev
    }
    refreshActions()
  }

  private fun refreshActions() {
    actionModel.removeAllElements()
    val dir = dirBox.selectedItem as? String
    if (dir != null) CobaltProjectDetector.detectActions(dir).forEach(actionModel::addElement)
    updatePreview()
  }

  private fun updatePreview() {
    val action = actionBox.selectedItem as? DetectedRunAction
    runButton.isEnabled = action != null
    previewField.text = action?.let(::commandLine).orEmpty()
    hintLabel.text = when {
      action == null -> CobaltRunBundle.message("run.toolwindow.no.actions")
      CobaltProjectDetector.findBinary(action.binary) == null ->
        CobaltRunBundle.message("run.toolwindow.tool.missing", action.binary, action.installHint)
      else -> ""
    }
  }

  private fun commandLine(action: DetectedRunAction): String =
    listOf(action.commandLine, extraArgsField.text.trim()).filter(String::isNotEmpty).joinToString(" ")

  private fun runSelected() {
    val action = actionBox.selectedItem as? DetectedRunAction ?: return
    val dir = dirBox.selectedItem as? String ?: return
    val settings = CobaltRunConfigurations.findOrAdd(project, dir, action, commandLine(action), environmentField.data)
    RunManager.getInstance(project).selectedConfiguration = settings
    ProgramRunnerUtil.executeConfiguration(settings, DefaultRunExecutor.getRunExecutorInstance())
  }
}
