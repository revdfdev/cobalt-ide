package dev.cobalt.run.launch

import com.intellij.execution.ExecutionException
import com.intellij.execution.RunManager
import com.intellij.execution.configurations.ConfigurationTypeUtil
import com.intellij.execution.configurations.RuntimeConfigurationError
import com.intellij.execution.configurations.RuntimeConfigurationWarning
import com.intellij.execution.executors.DefaultDebugExecutor
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.runners.ExecutionEnvironmentBuilder
import com.intellij.execution.runners.ExecutionUtil
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.util.concurrency.annotations.RequiresEdt
import com.intellij.util.execution.ParametersListUtil
import dev.cobalt.debug.CobaltDebugConfiguration
import dev.cobalt.debug.CobaltDebugConfigurationType
import dev.cobalt.debug.CobaltDebugOptions
import dev.cobalt.debug.DebugAdapterKind
import dev.cobalt.debug.DebugRequest
import dev.cobalt.debug.GoMode
import dev.cobalt.run.CobaltRunBundle

/** A `launch.json` configuration that Cobalt cannot start, with the reason for the user. */
internal class LaunchException(message: String) : Exception(message)

/**
 * Starts a `launch.json` configuration with the Cobalt debug adapters, in the Debug tool window of IntelliJ.
 * "Run Without Debugging" starts the same program with no debugger, in the Run tool window.
 */
internal object LaunchStarter {
  @RequiresEdt
  fun start(project: Project, launch: LaunchConfiguration, debug: Boolean) {
    val configuration = try {
      val currentFile = FileEditorManager.getInstance(project).selectedFiles.firstOrNull()?.takeIf { it.isInLocalFileSystem }?.path
      val context = VariableContext(launch.folder, currentFile)
      @Suppress("UNCHECKED_CAST")
      val resolved = launch.copy(attributes = LaunchVariables.resolve(launch.attributes, context) as Map<String, Any?>)
      createConfiguration(project, resolved)
    }
    catch (e: LaunchException) {
      showError(project, launch, e.message.orEmpty())
      return
    }
    catch (e: UnknownVariableException) {
      showError(project, launch, e.message.orEmpty())
      return
    }
    if (launch.string("preLaunchTask") != null) {
      Messages.showWarningDialog(project, CobaltRunBundle.message("launch.warning.pre.launch.task", launch.string("preLaunchTask").orEmpty()),
                                 CobaltRunBundle.message("run.debug.title"))
    }
    val executor = if (debug) DefaultDebugExecutor.getDebugExecutorInstance() else DefaultRunExecutor.getRunExecutorInstance()
    try {
      ExecutionEnvironmentBuilder.create(project, executor, configuration).buildAndExecute()
    }
    catch (e: ExecutionException) {
      ExecutionUtil.handleExecutionError(project, executor.toolWindowId, launch.name, e)
    }
  }

  /** A Cobalt Debug configuration in memory. It is not in the run configuration list of the toolbar. */
  private fun createConfiguration(project: Project, launch: LaunchConfiguration): CobaltDebugConfiguration {
    val adapter = adapterOf(launch)
    val type = ConfigurationTypeUtil.findConfigurationType(CobaltDebugConfigurationType::class.java)
    val factory = type.configurationFactories.first { it.id == adapter.factoryId }
    val configuration = RunManager.getInstance(project).createConfiguration(launch.name, factory).configuration as CobaltDebugConfiguration
    fill(configuration.getOptions(), adapter, launch)
    try {
      configuration.checkConfiguration()
    }
    catch (e: RuntimeConfigurationError) {
      throw LaunchException(e.localizedMessage)
    }
    catch (_: RuntimeConfigurationWarning) {
      // A warning, such as a missing tool, still lets the session start. The session reports the failure.
    }
    return configuration
  }

  private fun adapterOf(launch: LaunchConfiguration): DebugAdapterKind = when (launch.type) {
    "go" -> DebugAdapterKind.DELVE
    "lldb", "lldb-dap", "codelldb" -> DebugAdapterKind.LLDB
    "cppdbg" -> if (launch.string("MIMode") == "lldb") DebugAdapterKind.LLDB else DebugAdapterKind.GDB
    "gdb" -> DebugAdapterKind.GDB
    "node", "pwa-node" -> DebugAdapterKind.JS_DEBUG
    else -> throw LaunchException(CobaltRunBundle.message("launch.error.type", launch.type))
  }

  private fun fill(options: CobaltDebugOptions, adapter: DebugAdapterKind, launch: LaunchConfiguration) {
    options.adapter = adapter
    options.request = when (launch.request) {
      "launch" -> DebugRequest.LAUNCH
      "attach" -> DebugRequest.ATTACH
      else -> throw LaunchException(CobaltRunBundle.message("launch.error.request", launch.request))
    }
    options.program = launch.string("program")
    options.programArguments = ParametersListUtil.join(launch.strings("args"))
    options.workingDirectory = launch.string("cwd") ?: launch.folder
    options.environment = LinkedHashMap(environmentOf(launch))
    options.stopOnEntry = launch.boolean("stopOnEntry") || launch.boolean("stopAtEntry")
    options.goMode = goModeOf(launch)
    if (options.request == DebugRequest.ATTACH) {
      when (adapter) {
        DebugAdapterKind.JS_DEBUG -> options.attachPort = launch.int("port") ?: options.attachPort
        else -> options.processId = launch.int("processId") ?: launch.int("pid")
                                    ?: throw LaunchException(CobaltRunBundle.message("launch.error.process.id"))
      }
    }
  }

  /** VS Code and Delve use `env` as a map. The C/C++ extension uses `environment` as a list of `name` and `value`. */
  private fun environmentOf(launch: LaunchConfiguration): Map<String, String> {
    val cppEnvironment = (launch.attributes["environment"] as? List<*>).orEmpty().mapNotNull { entry ->
      val map = entry as? Map<*, *> ?: return@mapNotNull null
      val name = map["name"] as? String ?: return@mapNotNull null
      name to map["value"]?.toString().orEmpty()
    }
    return cppEnvironment.toMap() + launch.stringMap("env")
  }

  /** Delve's `auto` mode tests a `_test.go` file and debugs anything else. */
  private fun goModeOf(launch: LaunchConfiguration): GoMode = when (launch.string("mode")) {
    "test" -> GoMode.TEST
    "exec" -> GoMode.EXEC
    "debug", null -> GoMode.DEBUG
    "auto" -> if (launch.string("program").orEmpty().endsWith("_test.go")) GoMode.TEST else GoMode.DEBUG
    else -> throw LaunchException(CobaltRunBundle.message("launch.error.go.mode", launch.string("mode").orEmpty()))
  }

  private fun showError(project: Project, launch: LaunchConfiguration, message: String) {
    Messages.showErrorDialog(project, message, CobaltRunBundle.message("launch.error.title", launch.name))
  }
}
