package dev.cobalt.run

import com.intellij.execution.Executor
import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.actions.LazyRunConfigurationProducer
import com.intellij.execution.configuration.EnvironmentVariablesData
import com.intellij.execution.configuration.EnvironmentVariablesTextFieldWithBrowseButton
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationType
import com.intellij.execution.configurations.ConfigurationTypeBase
import com.intellij.execution.configurations.ConfigurationTypeUtil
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
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.TextFieldWithBrowseButton
import com.intellij.openapi.util.Ref
import com.intellij.psi.PsiElement
import com.intellij.ui.RawCommandLineEditor
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.execution.ParametersListUtil
import javax.swing.Icon
import javax.swing.JComponent

private val PACKAGE_MANAGERS = listOf("npm", "pnpm", "yarn", "bun")

/** The programs that run a JavaScript or TypeScript file. Node.js 23.6 and later run a TypeScript file without a flag. */
internal val SCRIPT_EXTENSIONS = listOf(".js", ".mjs", ".cjs", ".ts", ".mts", ".cts")

internal val SCRIPT_RUNNERS = listOf("node", "tsx", "ts-node", "bun", "deno")

private fun isScriptFile(name: String): Boolean = SCRIPT_EXTENSIONS.any(name::endsWith)

/**
 * A language tool that has a run configuration type of its own, as in GoLand or RustRover.
 * [commands] are the suggestions of the command field. A `null` [targetKey] means that the tool has no target field.
 */
internal enum class LanguageKind(
  val typeId: String,
  private val nameKey: String,
  val icon: Icon,
  val binary: String,
  val commands: List<String>,
  val defaultCommand: String,
  val targetKey: String?,
  val defaultTarget: String,
  val targetIsFile: Boolean,
  private val programArgsAfterSeparator: Boolean,
  private val hintKey: String,
) {
  GO("CobaltGo", "kind.go", AllIcons.Language.GO, "go", listOf("run", "test", "build", "vet", "generate"), "run",
     "kind.go.target", ".", false, false, "hint.go"),
  CARGO("CobaltCargo", "kind.cargo", AllIcons.Language.Rust, "cargo", listOf("run", "test", "build", "check", "clippy", "bench", "doc"), "run",
        null, "", false, true, "hint.rust"),
  CMAKE("CobaltCMake", "kind.cmake", AllIcons.Actions.Compile, "cmake", listOf("--build build", "-B build", "--install build"), "--build build",
        null, "", false, false, "hint.cmake"),
  MAKE("CobaltMake", "kind.make", AllIcons.Actions.Compile, "make", listOf("all", "build", "test", "clean", "install"), "",
       null, "", false, false, "hint.make"),
  REBAR3("CobaltRebar3", "kind.rebar3", AllIcons.General.Language, "rebar3", listOf("compile", "shell", "eunit", "ct", "release", "escriptize"), "compile",
         null, "", false, false, "hint.erlang"),
  DUNE("CobaltDune", "kind.dune", AllIcons.General.Language, "dune", listOf("build", "test", "exec"), "build",
       "kind.dune.target", "", false, true, "hint.ocaml"),
  NODE("CobaltNode", "kind.node", AllIcons.FileTypes.JavaScript, "node", emptyList(), "",
       "kind.node.target", "", true, false, "hint.node"),
  NPM("CobaltNpm", "kind.npm", AllIcons.FileTypes.JavaScript, "npm", listOf("dev", "start", "build", "test", "lint"), "dev",
      null, "", false, true, "hint.node"),
  EXECUTABLE("CobaltExecutable", "kind.executable", AllIcons.Nodes.Console, "", emptyList(), "",
             "kind.executable.target", "", true, false, "hint.executable");

  val displayName: String get() = CobaltRunBundle.message(nameKey)
  val description: String get() = CobaltRunBundle.message("$nameKey.description")
  val targetLabel: String? get() = targetKey?.let(CobaltRunBundle::message)
  val hasCommand: Boolean get() = this != NODE && this != EXECUTABLE

  fun binaryOf(options: LanguageRunOptions): String = when (this) {
    NPM -> options.packageManager?.takeIf(String::isNotBlank) ?: "npm"
    NODE -> options.packageManager?.takeIf { it in SCRIPT_RUNNERS } ?: "node"
    EXECUTABLE -> options.target.orEmpty()
    else -> binary
  }

  fun installHint(binary: String): String = CobaltRunBundle.message(hintKey, binary)

  /** The command line that [options] describe: the binary, the command, the tool options, the target and the program arguments. */
  fun commandLine(options: LanguageRunOptions): List<String> {
    val binary = binaryOf(options)
    val parts = mutableListOf(binary)
    val command = options.command.orEmpty().trim()
    when (this) {
      NPM -> if (binary == "yarn") parts += command else parts += listOf("run", command)
      NODE -> if (binary == "deno") parts += "run"
      EXECUTABLE -> Unit
      else -> parts += ParametersListUtil.parse(command)
    }
    parts += ParametersListUtil.parse(options.toolArguments.orEmpty())
    if (targetKey != null && this != EXECUTABLE) {
      options.target?.takeIf(String::isNotBlank)?.let(parts::add)
    }
    val programArgs = ParametersListUtil.parse(options.programArguments.orEmpty())
    if (programArgs.isNotEmpty()) {
      if (programArgsAfterSeparator) parts += "--"
      parts += programArgs
    }
    return parts
  }

  /** Fills [options] so that [commandLine] gives the command of [action]. */
  fun fill(options: LanguageRunOptions, action: DetectedRunAction) {
    val args = action.args
    when (this) {
      NODE -> {
        options.packageManager = action.binary
        val fileArgs = if (action.binary == "deno") args.drop(1) else args
        options.target = fileArgs.firstOrNull()
        options.programArguments = ParametersListUtil.join(fileArgs.drop(1))
      }
      NPM -> {
        options.packageManager = action.binary
        options.command = if (action.binary == "yarn") args.firstOrNull() else args.getOrNull(1)
      }
      else -> {
        options.command = args.firstOrNull().orEmpty()
        options.toolArguments = ParametersListUtil.join(args.drop(1))
      }
    }
  }

  val type: LanguageConfigurationType get() = ConfigurationTypeUtil.findConfigurationType(typeId) as LanguageConfigurationType

  companion object {
    /** The kind that runs [action] natively, or `null` when only the generic Cobalt Run configuration runs it. */
    fun of(action: DetectedRunAction): LanguageKind? = when (action.binary) {
      "go" -> GO
      "cargo" -> CARGO
      "cmake" -> CMAKE
      "make" -> MAKE
      "rebar3" -> REBAR3
      "dune" -> DUNE
      "node", "tsx", "ts-node" -> NODE
      "deno" -> NODE.takeIf { action.args.firstOrNull() == "run" && action.args.size >= 2 }
      "bun" -> if (action.args.firstOrNull() == "run" && action.args.size == 2) NPM else NODE.takeIf { action.args.size == 1 && isScriptFile(action.args.first()) }
      "npm", "pnpm" -> NPM.takeIf { action.args.firstOrNull() == "run" && action.args.size == 2 }
      "yarn" -> NPM.takeIf { action.args.size == 1 && action.args.first() != "install" }
      else -> null
    }
  }
}

internal abstract class LanguageConfigurationType(val kind: LanguageKind)
  : ConfigurationTypeBase(kind.typeId, kind.displayName, kind.description, kind.icon) {
  val factory: ConfigurationFactory = LanguageConfigurationFactory(this, kind).also(::addFactory)
}

internal class GoConfigurationType : LanguageConfigurationType(LanguageKind.GO)
internal class CargoConfigurationType : LanguageConfigurationType(LanguageKind.CARGO)
internal class CMakeConfigurationType : LanguageConfigurationType(LanguageKind.CMAKE)
internal class MakeConfigurationType : LanguageConfigurationType(LanguageKind.MAKE)
internal class Rebar3ConfigurationType : LanguageConfigurationType(LanguageKind.REBAR3)
internal class DuneConfigurationType : LanguageConfigurationType(LanguageKind.DUNE)
internal class NodeConfigurationType : LanguageConfigurationType(LanguageKind.NODE)
internal class NpmConfigurationType : LanguageConfigurationType(LanguageKind.NPM)
internal class ExecutableConfigurationType : LanguageConfigurationType(LanguageKind.EXECUTABLE)

private class LanguageConfigurationFactory(type: ConfigurationType, private val kind: LanguageKind) : ConfigurationFactory(type) {
  override fun getId(): String = kind.typeId

  override fun createTemplateConfiguration(project: Project): RunConfiguration {
    val configuration = LanguageRunConfiguration(project, this, kind, name)
    val options = configuration.getOptions()
    options.workingDirectory = project.basePath
    options.command = kind.defaultCommand
    options.target = kind.defaultTarget
    return configuration
  }

  override fun getOptionsClass(): Class<out BaseState> = LanguageRunOptions::class.java
}

class LanguageRunOptions : RunConfigurationOptions() {
  var command: String? by string()
  var target: String? by string()
  var toolArguments: String? by string()
  var programArguments: String? by string()
  var packageManager: String? by string()
  var workingDirectory: String? by string()
  var environment: MutableMap<String, String> by map()
  var isPassParentEnvironment: Boolean by property(true)
}

internal class LanguageRunConfiguration(project: Project, factory: ConfigurationFactory, val kind: LanguageKind, name: String)
  : RunConfigurationBase<LanguageRunOptions>(project, factory, name), CobaltCommandConfiguration {

  public override fun getOptions(): LanguageRunOptions = super.getOptions() as LanguageRunOptions

  override fun command(): List<String> = kind.commandLine(getOptions())

  override val workingDirectory: String? get() = getOptions().workingDirectory

  override fun getConfigurationEditor(): SettingsEditor<out RunConfiguration> = LanguageSettingsEditor(project, kind)

  override fun checkConfiguration() {
    val options = getOptions()
    if (kind.hasCommand && kind != LanguageKind.MAKE && options.command.isNullOrBlank()) {
      throw RuntimeConfigurationError(CobaltRunBundle.message("config.error.command"))
    }
    if (kind.targetKey != null && kind.defaultTarget.isEmpty() && kind != LanguageKind.DUNE && options.target.isNullOrBlank()) {
      throw RuntimeConfigurationError(CobaltRunBundle.message("config.error.target", kind.targetLabel.orEmpty()))
    }
    val directory = options.workingDirectory.orEmpty()
    if (!CobaltProcesses.isDirectory(directory)) throw RuntimeConfigurationError(CobaltRunBundle.message("config.error.directory", directory))
    val binary = kind.binaryOf(options)
    if (CobaltProcesses.resolveBinary(binary) == null) {
      throw RuntimeConfigurationWarning(CobaltRunBundle.message("config.warning.tool.missing", binary) + " " + kind.installHint(binary))
    }
  }

  override fun getState(executor: Executor, environment: ExecutionEnvironment): RunProfileState {
    val options = getOptions()
    return CobaltProcesses.terminalState(project, command(), options.workingDirectory.orEmpty(), options.environment, options.isPassParentEnvironment)
  }
}

private class LanguageSettingsEditor(project: Project, private val kind: LanguageKind) : SettingsEditor<LanguageRunConfiguration>() {
  private val commandField = ComboBox(kind.commands.toTypedArray()).apply { isEditable = true }
  private val choices = if (kind == LanguageKind.NODE) SCRIPT_RUNNERS else PACKAGE_MANAGERS
  private val packageManagerField = ComboBox(choices.toTypedArray())
  private val targetField = TextFieldWithBrowseButton().apply {
    if (kind.targetIsFile) addBrowseFolderListener(project, FileChooserDescriptorFactory.createSingleFileDescriptor())
  }
  private val toolArgumentsField = RawCommandLineEditor()
  private val programArgumentsField = RawCommandLineEditor()
  private val directoryField = TextFieldWithBrowseButton().apply {
    addBrowseFolderListener(project, FileChooserDescriptorFactory.createSingleFolderDescriptor())
  }
  private val environmentField = EnvironmentVariablesTextFieldWithBrowseButton()

  override fun createEditor(): JComponent = panel {
    if (kind == LanguageKind.NPM) {
      row(CobaltRunBundle.message("config.package.manager")) { cell(packageManagerField) }
    }
    if (kind == LanguageKind.NODE) {
      row(CobaltRunBundle.message("config.script.runner")) { cell(packageManagerField) }.rowComment(CobaltRunBundle.message("config.script.runner.comment"))
    }
    if (kind.hasCommand) {
      row(CobaltRunBundle.message(if (kind == LanguageKind.NPM) "config.script" else "config.tool.command")) {
        cell(commandField).align(AlignX.FILL)
      }
    }
    kind.targetLabel?.let { label ->
      row(label) { cell(targetField).align(AlignX.FILL) }
    }
    if (kind != LanguageKind.EXECUTABLE) {
      row(CobaltRunBundle.message("config.tool.options")) { cell(toolArgumentsField).align(AlignX.FILL) }
    }
    row(CobaltRunBundle.message("config.program.arguments")) { cell(programArgumentsField).align(AlignX.FILL) }
    row(CobaltRunBundle.message("config.directory")) { cell(directoryField).align(AlignX.FILL) }
    row(CobaltRunBundle.message("config.environment")) { cell(environmentField).align(AlignX.FILL) }
  }

  override fun resetEditorFrom(configuration: LanguageRunConfiguration) {
    val options = configuration.getOptions()
    commandField.selectedItem = options.command.orEmpty()
    packageManagerField.selectedItem = options.packageManager?.takeIf { it in choices } ?: choices.first()
    targetField.text = options.target.orEmpty()
    toolArgumentsField.text = options.toolArguments.orEmpty()
    programArgumentsField.text = options.programArguments.orEmpty()
    directoryField.text = options.workingDirectory.orEmpty()
    environmentField.data = EnvironmentVariablesData.create(options.environment, options.isPassParentEnvironment)
  }

  override fun applyEditorTo(configuration: LanguageRunConfiguration) {
    val options = configuration.getOptions()
    options.command = (commandField.editor.item as? String ?: commandField.selectedItem as? String).orEmpty().trim()
    options.packageManager = packageManagerField.selectedItem as? String
    options.target = targetField.text.trim()
    options.toolArguments = toolArgumentsField.text.trim()
    options.programArguments = programArgumentsField.text.trim()
    options.workingDirectory = directoryField.text.trim()
    options.environment = LinkedHashMap(environmentField.envs)
    options.isPassParentEnvironment = environmentField.isPassParentEnvs
  }
}

/** Makes a native run configuration of [kind] from a gutter icon or a project file, as [CobaltTargets.fromContext] finds it. */
internal abstract class LanguageConfigurationProducer(private val kind: LanguageKind) : LazyRunConfigurationProducer<LanguageRunConfiguration>() {
  override fun getConfigurationFactory(): ConfigurationFactory = kind.type.factory

  override fun setupConfigurationFromContext(
    configuration: LanguageRunConfiguration,
    context: ConfigurationContext,
    sourceElement: Ref<PsiElement>,
  ): Boolean {
    val target = CobaltTargets.fromContext(context)?.takeIf { LanguageKind.of(it.action) == kind } ?: return false
    CobaltRunConfigurations.apply(configuration, target)
    return true
  }

  override fun isConfigurationFromContext(configuration: LanguageRunConfiguration, context: ConfigurationContext): Boolean {
    val target = CobaltTargets.fromContext(context)?.takeIf { LanguageKind.of(it.action) == kind } ?: return false
    return CobaltRunConfigurations.runs(configuration, target)
  }
}

internal class GoConfigurationProducer : LanguageConfigurationProducer(LanguageKind.GO)
internal class CargoConfigurationProducer : LanguageConfigurationProducer(LanguageKind.CARGO)
internal class CMakeConfigurationProducer : LanguageConfigurationProducer(LanguageKind.CMAKE)
internal class MakeConfigurationProducer : LanguageConfigurationProducer(LanguageKind.MAKE)
internal class Rebar3ConfigurationProducer : LanguageConfigurationProducer(LanguageKind.REBAR3)
internal class DuneConfigurationProducer : LanguageConfigurationProducer(LanguageKind.DUNE)
internal class NodeConfigurationProducer : LanguageConfigurationProducer(LanguageKind.NODE)
internal class NpmConfigurationProducer : LanguageConfigurationProducer(LanguageKind.NPM)
