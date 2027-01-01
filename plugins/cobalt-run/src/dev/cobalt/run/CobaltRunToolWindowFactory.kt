package dev.cobalt.run

import com.intellij.execution.configuration.EnvironmentVariablesTextFieldWithBrowseButton
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.readAction
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootEvent
import com.intellij.openapi.roots.ModuleRootListener
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.DoubleClickListener
import com.intellij.ui.JBColor
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.ui.content.ContentFactory
import com.intellij.util.concurrency.annotations.RequiresEdt
import com.intellij.util.execution.ParametersListUtil
import com.intellij.util.ui.JBUI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JToggleButton
import javax.swing.ListSelectionModel

class CobaltRunToolWindowFactory : ToolWindowFactory, DumbAware {
  override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
    val panel = CobaltRunPanel(project)
    val content = ContentFactory.getInstance().createContent(panel, CobaltRunBundle.message("run.toolwindow.targets"), false).apply {
      isCloseable = false
      setDisposer(panel)
    }
    toolWindow.contentManager.addContent(content)
    panel.start()
  }
}

/** Lists what can run in the workspace. Run, a double-click or Enter starts the selected target in a tab of its own. */
private class CobaltRunPanel(private val project: Project) : JBPanel<CobaltRunPanel>(BorderLayout()), Disposable {
  private val targetModel = DefaultListModel<RunTarget>()
  private val targetList = JBList(targetModel).apply {
    selectionMode = ListSelectionModel.SINGLE_SELECTION
    cellRenderer = TargetRenderer()
  }
  private val hintLabel = JBLabel().apply { foreground = JBColor.ORANGE.darker() }
  private val extraArgsField = JBTextField("", 30)
  private val environmentField = EnvironmentVariablesTextFieldWithBrowseButton()
  private val runButton = JButton(CobaltRunBundle.message("run.toolwindow.run"))
  private var refreshJob: Job? = null

  init {
    border = JBUI.Borders.empty(6)

    val advancedPanel = JPanel(GridBagLayout()).apply {
      isVisible = false
      addField(0, "run.toolwindow.args", extraArgsField)
      addField(1, "run.toolwindow.env", environmentField)
    }
    val buttons = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 4, 0)).apply {
      add(runButton)
      add(JButton(CobaltRunBundle.message("run.toolwindow.refresh")).apply { addActionListener { refresh() } })
      add(JToggleButton(CobaltRunBundle.message("run.toolwindow.advanced")).apply {
        addActionListener { advancedPanel.isVisible = isSelected }
      })
    }

    add(JBScrollPane(targetList), BorderLayout.CENTER)
    add(JBPanel<JBPanel<*>>(BorderLayout(0, 4)).apply {
      add(advancedPanel, BorderLayout.NORTH)
      add(buttons, BorderLayout.CENTER)
      add(hintLabel, BorderLayout.SOUTH)
    }, BorderLayout.SOUTH)

    targetList.addListSelectionListener { updateHint() }
    targetList.addKeyListener(object : KeyAdapter() {
      override fun keyPressed(e: KeyEvent) {
        if (e.keyCode == KeyEvent.VK_ENTER) runSelected()
      }
    })
    object : DoubleClickListener() {
      override fun onDoubleClick(event: MouseEvent): Boolean {
        runSelected()
        return true
      }
    }.installOn(targetList)
    runButton.addActionListener { runSelected() }
    updateHint()
  }

  /** Starts the first search and follows the changes of the workspace folders. Call it after the panel has its disposer. */
  @RequiresEdt
  fun start() {
    project.messageBus.connect(this).subscribe(ModuleRootListener.TOPIC, object : ModuleRootListener {
      override fun rootsChanged(event: ModuleRootEvent) {
        ApplicationManager.getApplication().invokeLater({ refresh() }, ModalityState.any(), project.disposed)
      }
    })
    refresh()
  }

  override fun dispose() {
    refreshJob?.cancel()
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
  @RequiresEdt
  private fun refresh() {
    refreshJob?.cancel()
    targetList.emptyText.text = CobaltRunBundle.message("run.toolwindow.searching")
    refreshJob = project.service<CobaltRunScope>().scope.launch {
      val roots = readAction { CobaltProjectDetector.workspaceDirs(project) }
      val targets = withContext(Dispatchers.IO) { CobaltProjectDetector.findTargets(roots) }
      withContext(Dispatchers.EDT) { showTargets(roots.isEmpty(), targets) }
    }
  }

  @RequiresEdt
  private fun showTargets(noFolders: Boolean, targets: List<RunTarget>) {
    val previous = targetList.selectedValue
    targetModel.clear()
    targets.forEach(targetModel::addElement)
    val emptyText = targetList.emptyText
    emptyText.clear()
    if (noFolders) {
      emptyText.appendLine(CobaltRunBundle.message("run.toolwindow.no.folders"))
    }
    else {
      emptyText.appendLine(CobaltRunBundle.message("run.toolwindow.nothing.to.run"))
      emptyText.appendLine(CobaltRunBundle.message("run.toolwindow.nothing.to.run.details"), SimpleTextAttributes.GRAYED_ATTRIBUTES, null)
    }
    val index = targets.indexOf(previous).takeIf { it >= 0 } ?: 0
    if (targets.isNotEmpty()) targetList.selectedIndex = index
    updateHint()
  }

  private fun updateHint() {
    val target = targetList.selectedValue
    runButton.isEnabled = target != null
    hintLabel.text = when {
      target == null -> ""
      CobaltProjectDetector.findBinary(target.action.binary) == null ->
        CobaltRunBundle.message("run.toolwindow.tool.missing", target.action.binary, target.action.installHint)
      else -> ""
    }
  }

  private fun runSelected() {
    val target = targetList.selectedValue ?: return
    val request = RunRequest(
      target = target,
      extraArgs = ParametersListUtil.parse(extraArgsField.text.trim()),
      environment = environmentField.envs,
      passParentEnvironment = environmentField.isPassParentEnvs,
    )
    project.service<CobaltRunner>().run(request)
  }
}

private class TargetRenderer : ColoredListCellRenderer<RunTarget>() {
  override fun customizeCellRenderer(list: JList<out RunTarget>, value: RunTarget?, index: Int, selected: Boolean, hasFocus: Boolean) {
    value ?: return
    append(value.action.label)
    append("   ${value.displayDirectory}", SimpleTextAttributes.GRAYED_ATTRIBUTES)
    append("   ${value.action.commandLine}", SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES)
  }
}
