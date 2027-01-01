package dev.cobalt.run

import com.intellij.execution.RunManager
import com.intellij.execution.RunnerAndConfigurationSettings
import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.actions.LazyRunConfigurationProducer
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.RunConfiguration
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
  /**
   * Returns the configuration that runs the command of [target], or adds a new one. An edited configuration stays as it is.
   * A target of a Cobalt language gets the native configuration of the language, and any other target gets a Cobalt Run configuration.
   */
  @RequiresEdt
  fun findOrAdd(project: Project, target: RunTarget): RunnerAndConfigurationSettings {
    val runManager = RunManager.getInstance(project)
    val factory = factoryFor(target)
    val existing = runManager.getConfigurationSettingsList(factory.type).firstOrNull { runs(it.configuration, target) }
    if (existing != null) return existing

    val settings = runManager.createConfiguration(configurationName(target), factory)
    apply(settings.configuration, target)
    runManager.setUniqueNameIfNeeded(settings)
    runManager.addConfiguration(settings)
    return settings
  }

  fun apply(configuration: RunConfiguration, target: RunTarget) {
    configuration.name = configurationName(target)
    when (configuration) {
      is LanguageRunConfiguration -> {
        val options = configuration.getOptions()
        options.workingDirectory = target.directory
        options.target = null
        configuration.kind.fill(options, target.action)
      }
      is CobaltRunConfiguration -> {
        configuration.getOptions().commandLine = target.action.commandLine
        configuration.getOptions().workingDirectory = target.directory
      }
    }
  }

  fun runs(configuration: RunConfiguration, target: RunTarget): Boolean =
    configuration is CobaltCommandConfiguration &&
    configuration.workingDirectory == target.directory &&
    configuration.command() == listOf(target.action.binary) + target.action.args

  fun configurationName(target: RunTarget): String =
    if (target.directory == target.displayDirectory) target.action.label
    else CobaltRunBundle.message("configuration.name.in.directory", target.action.label, target.displayDirectory)

  private fun factoryFor(target: RunTarget): ConfigurationFactory =
    LanguageKind.of(target.action)?.type?.factory ?: runConfigurationType<CobaltRunConfigurationType>().factory
}

internal object CobaltTargets {
  /** The target of a gutter icon on a `main` function or a test, or of a project file such as `Cargo.toml` or a `.sh` file. */
  fun fromContext(context: ConfigurationContext): RunTarget? {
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

/** Makes a Cobalt Run configuration for a target that no native configuration of a language runs, such as a `.sh` file. */
internal class CobaltRunConfigurationProducer : LazyRunConfigurationProducer<CobaltRunConfiguration>() {
  override fun getConfigurationFactory(): ConfigurationFactory = runConfigurationType<CobaltRunConfigurationType>().factory

  override fun setupConfigurationFromContext(
    configuration: CobaltRunConfiguration,
    context: ConfigurationContext,
    sourceElement: Ref<PsiElement>,
  ): Boolean {
    val target = genericTarget(context) ?: return false
    CobaltRunConfigurations.apply(configuration, target)
    return true
  }

  override fun isConfigurationFromContext(configuration: CobaltRunConfiguration, context: ConfigurationContext): Boolean {
    val target = genericTarget(context) ?: return false
    return CobaltRunConfigurations.runs(configuration, target)
  }

  private fun genericTarget(context: ConfigurationContext): RunTarget? =
    CobaltTargets.fromContext(context)?.takeIf { LanguageKind.of(it.action) == null }
}
