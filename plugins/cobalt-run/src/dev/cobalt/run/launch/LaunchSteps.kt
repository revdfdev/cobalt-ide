package dev.cobalt.run.launch

import com.intellij.execution.BeforeRunTask
import com.intellij.execution.BeforeRunTaskProvider
import com.intellij.execution.configurations.RunConfiguration
import com.intellij.execution.runners.ExecutionEnvironment
import com.intellij.openapi.actionSystem.DataContext
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.Task
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.Key
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import dev.cobalt.debug.CobaltDebugConfiguration
import dev.cobalt.run.CobaltRunBundle
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException

/** One step before a `launch.json` session. A build step returns the path of the program that it built. */
internal fun interface LaunchStep {
  @RequiresBackgroundThread
  fun run(indicator: ProgressIndicator): String?
}

/** Runs the `preLaunchTask` of a configuration from `tasks.json`. */
internal class PreLaunchTaskStep(private val folder: String, private val label: String, private val context: VariableContext) : LaunchStep {
  override fun run(indicator: ProgressIndicator): String? {
    for (command in TasksJson.commands(folder, label, context)) {
      indicator.checkCanceled()
      LaunchBuild.runTask(command, indicator)
    }
    return null
  }
}

/**
 * The steps of a `launch.json` configuration, as a before-run task of IntelliJ.
 * IntelliJ runs it before each start and again when the user clicks Rerun, so the program is always built from the current code.
 * Only [LaunchStarter] makes this task. It is never in the Before Launch list of a saved configuration.
 */
internal class LaunchStepsTask(val launchName: String, val steps: List<LaunchStep>) : BeforeRunTask<LaunchStepsTask>(LaunchStepsProvider.ID) {
  init {
    isEnabled = true
  }
}

internal class LaunchStepsProvider : BeforeRunTaskProvider<LaunchStepsTask>() {
  override fun getId(): Key<LaunchStepsTask> = ID

  override fun getName(): String = CobaltRunBundle.message("launch.steps.name")

  override fun createTask(runConfiguration: RunConfiguration): LaunchStepsTask? = null

  /** Runs the steps with a progress bar, and waits for them. IntelliJ calls it on a pooled thread. */
  @RequiresBackgroundThread
  override fun executeTask(context: DataContext, configuration: RunConfiguration, environment: ExecutionEnvironment, task: LaunchStepsTask): Boolean {
    val project = environment.project
    val done = CompletableFuture<Boolean>()
    object : Task.Backgroundable(project, CobaltRunBundle.message("launch.build.title", task.launchName), true) {
      override fun run(indicator: ProgressIndicator) {
        for (step in task.steps) {
          indicator.checkCanceled()
          val program = step.run(indicator) ?: continue
          (configuration as CobaltDebugConfiguration).getOptions().program = program
        }
      }

      override fun onSuccess() {
        done.complete(true)
      }

      override fun onCancel() {
        done.complete(false)
      }

      override fun onThrowable(error: Throwable) {
        done.complete(false)
        if (error is LaunchException) {
          Messages.showErrorDialog(project, error.message, CobaltRunBundle.message("launch.error.title", task.launchName))
        }
        else {
          super.onThrowable(error)
        }
      }
    }.queue()
    return try {
      done.get()
    }
    catch (_: InterruptedException) {
      Thread.currentThread().interrupt()
      false
    }
    catch (_: ExecutionException) {
      false
    }
  }

  companion object {
    val ID: Key<LaunchStepsTask> = Key.create("CobaltLaunchSteps")
  }
}
