package dev.cobalt.debug

import com.intellij.execution.configuration.EnvironmentVariablesData
import com.intellij.execution.configuration.EnvironmentVariablesTextFieldWithBrowseButton
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.ui.RawCommandLineEditor
import com.intellij.ui.SimpleListCellRenderer
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.Row
import com.intellij.ui.dsl.builder.panel
import javax.swing.JComponent

internal class CobaltDebugSettingsEditor(project: Project) : SettingsEditor<CobaltDebugConfiguration>() {
  private val requestBox = ComboBox(DebugRequest.entries.toTypedArray()).apply {
    renderer = SimpleListCellRenderer.create<DebugRequest>("") { it.displayName }
  }
  private val goModeBox = ComboBox(GoMode.entries.toTypedArray()).apply {
    renderer = SimpleListCellRenderer.create<GoMode>("") { it.displayName }
  }
  private val programField = TextFieldWithBrowseButton().apply {
    addBrowseFolderListener(project, FileChooserDescriptorFactory.singleFileOrDir())
  }
  private val argumentsField = RawCommandLineEditor()
  private val workingDirectoryField = TextFieldWithBrowseButton().apply {
    addBrowseFolderListener(project, FileChooserDescriptorFactory.singleDir())
  }
  private val environmentField = EnvironmentVariablesTextFieldWithBrowseButton()
  private val processIdField = JBTextField()
  private val attachPortField = JBTextField()
  private val stopOnEntryBox = JBCheckBox(CobaltDebugBundle.message("config.stopOnEntry"))

  private var adapter = DebugAdapterKind.DELVE
  private var goModeRow: Row? = null
  private var processIdRow: Row? = null
  private var attachPortRow: Row? = null

  override fun createEditor(): JComponent {
    val editor = panel {
      row(CobaltDebugBundle.message("config.request")) { cell(requestBox) }
      goModeRow = row(CobaltDebugBundle.message("config.goMode")) { cell(goModeBox) }
      row(CobaltDebugBundle.message("config.program")) { cell(programField).align(AlignX.FILL) }
      row(CobaltDebugBundle.message("config.arguments")) { cell(argumentsField).align(AlignX.FILL) }
      row(CobaltDebugBundle.message("config.workingDirectory")) { cell(workingDirectoryField).align(AlignX.FILL) }
      row(CobaltDebugBundle.message("config.environment")) { cell(environmentField).align(AlignX.FILL) }
      processIdRow = row(CobaltDebugBundle.message("config.processId")) { cell(processIdField) }
      attachPortRow = row(CobaltDebugBundle.message("config.attachPort")) { cell(attachPortField) }
      row { cell(stopOnEntryBox) }
    }
    updateRows()
    return editor
  }

  override fun resetEditorFrom(configuration: CobaltDebugConfiguration) {
    val options = configuration.getOptions()
    adapter = options.adapter
    requestBox.item = options.request
    goModeBox.item = options.goMode
    programField.text = options.program.orEmpty()
    argumentsField.text = options.programArguments.orEmpty()
    workingDirectoryField.text = options.workingDirectory.orEmpty()
    environmentField.data = EnvironmentVariablesData.create(options.environment, true)
    processIdField.text = if (options.processId > 0) options.processId.toString() else ""
    attachPortField.text = options.attachPort.toString()
    stopOnEntryBox.isSelected = options.stopOnEntry
    updateRows()
  }

  override fun applyEditorTo(configuration: CobaltDebugConfiguration) {
    val options = configuration.getOptions()
    options.request = requestBox.item ?: DebugRequest.LAUNCH
    options.goMode = goModeBox.item ?: GoMode.DEBUG
    options.program = programField.text.trim()
    options.programArguments = argumentsField.text
    options.workingDirectory = workingDirectoryField.text.trim()
    options.environment = LinkedHashMap(environmentField.envs)
    options.processId = processIdField.text.trim().toIntOrNull() ?: 0
    options.attachPort = attachPortField.text.trim().toIntOrNull() ?: 0
    options.stopOnEntry = stopOnEntryBox.isSelected
  }

  private fun updateRows() {
    goModeRow?.visible(adapter == DebugAdapterKind.DELVE)
    attachPortRow?.visible(adapter == DebugAdapterKind.JS_DEBUG)
    processIdRow?.visible(adapter != DebugAdapterKind.JS_DEBUG)
  }
}
