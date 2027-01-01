package dev.cobalt.debug

import com.intellij.execution.ExecutionException
import com.intellij.execution.Executor
import com.intellij.execution.configurations.CommandLineState
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.ConfigurationType
import com.intellij.execution.configurations.ConfigurationTypeBase
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.configurations.RunConfigurationBase
import com.intellij.execution.configurations.RunConfigurationOptions
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.execution.process.KillableColoredProcessHandler
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessTerminatedListener
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.icons.AllIcons
import com.intellij.openapi.components.BaseState
import com.intellij.openapi.options.SettingsEditor
import com.intellij.openapi.project.Project

private const val DEFAULT_INSPECTOR_PORT = 9229

/** The run configuration type "Cobalt Debug", with one factory for each [DebugAdapterKind]. */
class CobaltDebugConfigurationType : ConfigurationTypeBase(
  ID,
  CobaltDebugBundle.message("configuration.type.name"),
  CobaltDebugBundle.message("configuration.type.description"),
  AllIcons.Actions.StartDebugger,
) {
  init {
    for (kind in DebugAdapterKind.entries) {
      addFactory(DapConfigurationFactory(this, kind))
    }
  }

  companion object {
    const val ID: String = "CobaltDebug"
  }
}

internal class DapConfigurationFactory(type: ConfigurationType, private val kind: DebugAdapterKind) : ConfigurationFactory(type) {
  override fun getId(): String = kind.factoryId

  override fun getName(): String = kind.displayName

  override fun createTemplateConfiguration(project: Project): RunConfiguration {
    val configuration = CobaltDebugConfiguration(project, this, kind.displayName)
    configuration.getOptions().adapter = kind
    return configuration
  }

  override fun getOptionsClass(): Class<out BaseState> = CobaltDebugOptions::class.java
}

class CobaltDebugOptions : RunConfigurationOptions() {
  var adapter: DebugAdapterKind by enum(DebugAdapterKind.DELVE)
  var request: DebugRequest by enum(DebugRequest.LAUNCH)
  var goMode: GoMode by enum(GoMode.DEBUG)
  var program: String? by string()
  var programArguments: String? by string()
  var workingDirectory: String? by string()
  var environment: MutableMap<String, String> by map()
  var processId: Int by property(0)
  var attachPort: Int by property(DEFAULT_INSPECTOR_PORT)
  var stopOnEntry: Boolean by property(false)

  /** The `runtimeExecutable` of a js-debug launch, such as `tsx` for TypeScript. Empty means Node.js. */
  var runtimeExecutable: String? by string()
}

class CobaltDebugConfiguration(project: Project, factory: ConfigurationFactory, name: String)
  : RunConfigurationBase<CobaltDebugOptions>(project, factory, name) {

  public override fun getOptions(): CobaltDebugOptions = super.getOptions() as CobaltDebugOptions

  override fun getConfigurationEditor(): SettingsEditor<out RunConfiguration> = CobaltDebugSettingsEditor(project)

  override fun checkConfiguration() {
    val options = getOptions()
    when (options.request) {
      DebugRequest.LAUNCH -> {
        if (options.program.isNullOrBlank()) {
          throw RuntimeConfigurationError(CobaltDebugBundle.message("config.error.program"))
        }
      }
      DebugRequest.ATTACH -> when (options.adapter) {
        DebugAdapterKind.JS_DEBUG -> {
          if (options.attachPort !in 1..65535) {
            throw RuntimeConfigurationError(CobaltDebugBundle.message("config.error.attachPort"))
          }
        }
        DebugAdapterKind.DELVE, DebugAdapterKind.LLDB, DebugAdapterKind.GDB -> {
          if (options.processId <= 0) {
            throw RuntimeConfigurationError(CobaltDebugBundle.message("config.error.processId"))
          }
        }
      }
    }
  }

  override fun getState(executor: Executor, environment: ExecutionEnvironment): RunProfileState = CobaltRunState(environment, this)
}

/** Runs the program without a debugger. The Debug executor uses [CobaltDebugRunner] instead. */
internal class CobaltRunState(environment: ExecutionEnvironment, private val configuration: CobaltDebugConfiguration) : CommandLineState(environment) {
  override fun startProcess(): ProcessHandler {
    val options = configuration.getOptions()
    when (options.request) {
      DebugRequest.LAUNCH -> Unit
      DebugRequest.ATTACH -> throw ExecutionException(CobaltDebugBundle.message("run.error.attach"))
    }
    val handler = KillableColoredProcessHandler(DapLaunchSpecs.runCommandLine(configuration.project, options))
    ProcessTerminatedListener.attach(handler)
    return handler
  }
}
