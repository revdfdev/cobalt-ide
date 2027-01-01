package dev.cobalt.run

import com.intellij.execution.ExecutionException
import com.intellij.execution.Executor
import com.intellij.execution.configurations.RunProfile
import com.intellij.execution.configurations.RunProfileState
import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.execution.runners.ExecutionEnvironmentBuilder
import com.intellij.execution.runners.ExecutionUtil
import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.intellij.util.concurrency.annotations.RequiresEdt
import javax.swing.Icon

/**
 * Runs [target] as the Run and Debug view does: in the Run tool window, with no run configuration.
 * The Run tool window gives Rerun and Stop.
 */
internal class CobaltTargetProfile(private val target: RunTarget) : RunProfile {
  override fun getName(): String = CobaltRunConfigurations.configurationName(target)

  override fun getIcon(): Icon = LanguageKind.of(target.action)?.icon ?: AllIcons.Actions.Execute

  override fun getState(executor: Executor, environment: ExecutionEnvironment): RunProfileState =
    CobaltProcesses.terminalState(environment.project, listOf(target.action.binary) + target.action.args, target.directory, emptyMap(), true)
}

internal object CobaltTargetRun {
  @RequiresEdt
  fun run(project: Project, target: RunTarget) {
    val executor = DefaultRunExecutor.getRunExecutorInstance()
    try {
      ExecutionEnvironmentBuilder.create(project, executor, CobaltTargetProfile(target)).buildAndExecute()
    }
    catch (e: ExecutionException) {
      ExecutionUtil.handleExecutionError(project, executor.toolWindowId, CobaltRunConfigurations.configurationName(target), e)
    }
  }
}
