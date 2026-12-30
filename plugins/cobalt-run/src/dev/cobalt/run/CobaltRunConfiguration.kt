package dev.cobalt.run

import com.intellij.execution.Executor
import com.intellij.execution.configuration.EnvironmentVariablesData
import com.intellij.execution.configuration.EnvironmentVariablesTextFieldWithBrowseButton
import com.intellij.execution.configurations.CommandLineState
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationType
import com.intellij.execution.configurations.ConfigurationTypeBase
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.configurations.RunConfigurationBase
import com.intellij.execution.configurations.RunConfigurationOptions
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.execution.configurations.RuntimeConfigurationWarning
import com.intellij.execution.process.KillableColoredProcessHandler
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessTerminatedListener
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
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import javax.swing.JComponent

/** The run configuration type "Cobalt Run". It runs one command in one directory. */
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
  : RunConfigurationBase<CobaltRunOptions>(project, factory, name) {

  public override fun getOptions(): CobaltRunOptions = super.getOptions() as CobaltRunOptions

  override fun getConfigurationEditor(): SettingsEditor<out RunConfiguration> = CobaltRunSettingsEditor(project)

  override fun checkConfiguration() {
    val binary = command().firstOrNull() ?: throw RuntimeConfigurationError(CobaltRunBundle.message("config.error.command"))
    val directory = getOptions().workingDirectory.orEmpty()
    if (!isDirectory(directory)) throw RuntimeConfigurationError(CobaltRunBundle.message("config.error.directory", directory))
    val isPath = '/' in binary || '\\' in binary
    if (!isPath && CobaltProjectDetector.findBinary(binary) == null) {
      throw RuntimeConfigurationWarning(CobaltRunBundle.message("config.warning.tool.missing", binary))
    }
  }

  override fun getState(executor: Executor, environment: ExecutionEnvironment): RunProfileState = object : CommandLineState(environment) {
    override fun startProcess(): ProcessHandler {
      val handler = KillableColoredProcessHandler(createCommandLine())
      ProcessTerminatedListener.attach(handler)
      return handler
    }
  }

  private fun createCommandLine(): GeneralCommandLine {
    val options = getOptions()
    val command = command()
    val binary = command.first()
    return GeneralCommandLine(CobaltProjectDetector.findBinary(binary) ?: binary)
      .withParameters(command.drop(1))
      .withWorkDirectory(options.workingDirectory)
      .withCharset(StandardCharsets.UTF_8)
      .withEnvironment(options.environment)
      .withParentEnvironmentType(
        if (options.isPassParentEnvironment) GeneralCommandLine.ParentEnvironmentType.CONSOLE
        else GeneralCommandLine.ParentEnvironmentType.NONE
      )
  }

  private fun command(): List<String> = ParametersListUtil.parse(getOptions().commandLine.orEmpty())

  private fun isDirectory(path: String): Boolean = try {
    path.isNotBlank() && Files.isDirectory(Path.of(path))
  }
  catch (_: InvalidPathException) {
    false
  }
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
