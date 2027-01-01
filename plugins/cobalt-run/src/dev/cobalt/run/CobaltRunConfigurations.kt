package dev.cobalt.run

import com.intellij.execution.RunManager
import com.intellij.execution.RunnerAndConfigurationSettings
import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.actions.LazyRunConfigurationProducer
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.runConfigurationType
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.readAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.util.Ref
import com.intellij.psi.PsiElement
import com.intellij.util.concurrency.annotations.RequiresEdt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.InvalidPathException
import java.nio.file.Path

private const val MAX_INITIAL_CONFIGURATIONS = 10
private const val INITIALIZED_KEY = "dev.cobalt.run.configurations.initialized"

internal object CobaltRunConfigurations {
  /** Returns the configuration that runs the command of [target], or adds a new one. An edited configuration stays as it is. */
  @RequiresEdt
  fun findOrAdd(project: Project, target: RunTarget): RunnerAndConfigurationSettings {
    val runManager = RunManager.getInstance(project)
    val type = runConfigurationType<CobaltRunConfigurationType>()
    val commandLine = target.action.commandLine
    val existing = runManager.getConfigurationSettingsList(type).firstOrNull { settings ->
      val options = (settings.configuration as? CobaltRunConfiguration)?.getOptions()
      options != null && options.commandLine == commandLine && options.workingDirectory == target.directory
    }
    if (existing != null) return existing

    val settings = runManager.createConfiguration(configurationName(target), type.factory)
    apply(settings.configuration as CobaltRunConfiguration, target)
    runManager.setUniqueNameIfNeeded(settings)
    runManager.addConfiguration(settings)
    return settings
  }

  fun apply(configuration: CobaltRunConfiguration, target: RunTarget) {
    configuration.name = configurationName(target)
    configuration.getOptions().commandLine = target.action.commandLine
    configuration.getOptions().workingDirectory = target.directory
  }

  fun configurationName(target: RunTarget): String =
    if (target.directory == target.displayDirectory) target.action.label
    else CobaltRunBundle.message("configuration.name.in.directory", target.action.label, target.displayDirectory)
}

/** Adds configurations for the targets of a new project, so that the Run button of the main toolbar works at once. */
internal class CobaltRunStartupActivity : ProjectActivity {
  override suspend fun execute(project: Project) {
    val properties = PropertiesComponent.getInstance(project)
    if (properties.getBoolean(INITIALIZED_KEY)) return

    val runManager = RunManager.getInstanceAsync(project)
    if (runManager.allSettings.isNotEmpty()) return
    val roots = readAction { CobaltProjectDetector.workspaceDirs(project) }
    // The first target of each project file is its main command, such as "cargo run" for Cargo.toml.
    val targets = withContext(Dispatchers.IO) { CobaltProjectDetector.findTargets(roots) }
      .distinctBy { it.directory to it.action.source }
      .take(MAX_INITIAL_CONFIGURATIONS)
    if (targets.isEmpty()) return

    withContext(Dispatchers.EDT) {
      val added = targets.map { CobaltRunConfigurations.findOrAdd(project, it) }
      if (runManager.selectedConfiguration == null) runManager.selectedConfiguration = added.first()
      // The user can delete these configurations. They must not come back.
      properties.setValue(INITIALIZED_KEY, true)
    }
  }
}

/**
 * Makes a Cobalt run configuration from the context: a gutter icon on a `main` function or a test,
 * or a project file such as `Cargo.toml`, `package.json` or a `.sh` file in the Project view or the editor.
 */
internal class CobaltRunConfigurationProducer : LazyRunConfigurationProducer<CobaltRunConfiguration>() {
  override fun getConfigurationFactory(): ConfigurationFactory = runConfigurationType<CobaltRunConfigurationType>().factory

  override fun setupConfigurationFromContext(
    configuration: CobaltRunConfiguration,
    context: ConfigurationContext,
    sourceElement: Ref<PsiElement>,
  ): Boolean {
    val target = findTarget(context) ?: return false
    CobaltRunConfigurations.apply(configuration, target)
    return true
  }

  override fun isConfigurationFromContext(configuration: CobaltRunConfiguration, context: ConfigurationContext): Boolean {
    val target = findTarget(context) ?: return false
    val options = configuration.getOptions()
    return options.commandLine == target.action.commandLine && options.workingDirectory == target.directory
  }

  private fun findTarget(context: ConfigurationContext): RunTarget? {
    val location = context.location ?: return null
    CobaltGutterTargets.find(location.psiElement)?.let { return it }
    val file = location.virtualFile?.takeIf { it.isInLocalFileSystem && !it.isDirectory } ?: return null
    val directory = file.parent ?: return null
    val path = try {
      Path.of(directory.path)
    }
    catch (_: InvalidPathException) {
      return null
    }
    val action = CobaltProjectDetector.detectActions(path).firstOrNull { it.source == file.name } ?: return null
    return RunTarget(directory.path, directory.name, action)
  }
}
