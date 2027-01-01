package dev.cobalt.run

import com.intellij.execution.Executor
import com.intellij.execution.configuration.EnvironmentVariablesData
import com.intellij.execution.configuration.EnvironmentVariablesTextFieldWithBrowseButton
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationType
import com.intellij.execution.configurations.ConfigurationTypeBase
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.configurations.RunConfigurationBase
import com.intellij.execution.configurations.RunConfigurationOptions
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.execution.configurations.RuntimeConfigurationWarning
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.icons.AllIcons
import com.intellij.openapi.components.BaseState
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.ui.RawCommandLineEditor
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.execution.ParametersListUtil
import javax.swing.JComponent

/** The run configuration type "Cobalt Run". It runs one command in one directory, for each Cobalt language. */
class CobaltRunConfigurationType : ConfigurationTypeBase(
  ID,
  CobaltRunBundle.message("configuration.type.name"),
  CobaltRunBundle.message("configuration.type.description"),
  AllIcons.Actions.Execute,
) {
  internal val factory: ConfigurationFactory = CobaltRunConfigurationFactory(this).also(::addFactory)

  companion object {
    const val ID: String = "CobaltRun"
  }
}

private class CobaltRunConfigurationFactory(type: ConfigurationType) : ConfigurationFactory(type) {
  override fun getId(): String = CobaltRunConfigurationType.ID

  override fun createTemplateConfiguration(project: Project): RunConfiguration {
    val configuration = CobaltRunConfiguration(project, this, name)
    configuration.getOptions().workingDirectory = project.basePath
    return configuration
  }

  override fun getOptionsClass(): Class<out BaseState> = CobaltRunOptions::class.java
}

class CobaltRunOptions : RunConfigurationOptions() {
  var commandLine: String? by string()
  var workingDirectory: String? by string()
  var environment: MutableMap<String, String> by map()
  var isPassParentEnvironment: Boolean by property(true)
}

class CobaltRunConfiguration(project: Project, factory: ConfigurationFactory, name: String)
  : RunConfigurationBase<CobaltRunOptions>(project, factory, name), CobaltCommandConfiguration {

  public override fun getOptions(): CobaltRunOptions = super.getOptions() as CobaltRunOptions

  override fun getConfigurationEditor(): SettingsEditor<out RunConfiguration> = CobaltRunSettingsEditor(project)

  override fun checkConfiguration() {
    val binary = command().firstOrNull() ?: throw RuntimeConfigurationError(CobaltRunBundle.message("config.error.command"))
    val directory = getOptions().workingDirectory.orEmpty()
    if (!CobaltProcesses.isDirectory(directory)) throw RuntimeConfigurationError(CobaltRunBundle.message("config.error.directory", directory))
    if (CobaltProcesses.resolveBinary(binary) == null) {
      throw RuntimeConfigurationWarning(CobaltRunBundle.message("config.warning.tool.missing", binary))
    }
  }

  override fun getState(executor: Executor, environment: ExecutionEnvironment): RunProfileState {
    val options = getOptions()
    return CobaltProcesses.terminalState(project, command(), options.workingDirectory.orEmpty(), options.environment, options.isPassParentEnvironment)
  }

  override fun command(): List<String> = ParametersListUtil.parse(getOptions().commandLine.orEmpty())

  override val workingDirectory: String? get() = getOptions().workingDirectory
}

private class CobaltRunSettingsEditor(project: Project) : SettingsEditor<CobaltRunConfiguration>() {
  private val commandField = RawCommandLineEditor()
  private val directoryField = TextFieldWithBrowseButton().apply {
    addBrowseFolderListener(project, FileChooserDescriptorFactory.createSingleFolderDescriptor())
  }
  private val environmentField = EnvironmentVariablesTextFieldWithBrowseButton()

  override fun createEditor(): JComponent = panel {
    row(CobaltRunBundle.message("config.command")) { cell(commandField).align(AlignX.FILL) }
    row(CobaltRunBundle.message("config.directory")) { cell(directoryField).align(AlignX.FILL) }
    row(CobaltRunBundle.message("config.environment")) { cell(environmentField).align(AlignX.FILL) }
  }

  override fun resetEditorFrom(configuration: CobaltRunConfiguration) {
    val options = configuration.getOptions()
    commandField.text = options.commandLine.orEmpty()
    directoryField.text = options.workingDirectory.orEmpty()
    environmentField.data = EnvironmentVariablesData.create(options.environment, options.isPassParentEnvironment)
  }

  override fun applyEditorTo(configuration: CobaltRunConfiguration) {
    val options = configuration.getOptions()
    options.commandLine = commandField.text.trim()
    options.workingDirectory = directoryField.text.trim()
    options.environment = LinkedHashMap(environmentField.envs)
    options.isPassParentEnvironment = environmentField.isPassParentEnvs
  }
}
