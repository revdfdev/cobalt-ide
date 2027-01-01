package dev.cobalt.run

import com.intellij.execution.RunManager
import com.intellij.execution.RunnerAndConfigurationSettings
import com.intellij.execution.actions.ConfigurationContext
import com.intellij.execution.actions.LazyRunConfigurationProducer
import com.intellij.execution.configuration.EnvironmentVariablesData
import com.intellij.execution.configurations.ConfigurationFactory
import com.intellij.execution.configurations.runConfigurationType
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.readAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.util.Ref
import com.intellij.psi.PsiElement
import com.intellij.util.PathUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val MAX_INITIAL_CONFIGURATIONS = 10
private const val INITIALIZED_KEY = "dev.cobalt.run.configurations.initialized"

internal object CobaltRunConfigurations {
  /** Returns the configuration that runs exactly this command, or adds a new one. An edited configuration stays as it is. */
  fun findOrAdd(
    project: Project,
    directory: String,
    action: DetectedRunAction,
    commandLine: String = action.commandLine,
    environment: EnvironmentVariablesData = EnvironmentVariablesData.DEFAULT,
  ): RunnerAndConfigurationSettings {
    val runManager = RunManager.getInstance(project)
    val type = runConfigurationType<CobaltRunConfigurationType>()
    val existing = runManager.getConfigurationSettingsList(type).firstOrNull { settings ->
      val options = (settings.configuration as? CobaltRunConfiguration)?.getOptions()
      options != null &&
      options.commandLine == commandLine &&
      options.workingDirectory == directory &&
      options.environment == environment.envs &&
      options.isPassParentEnvironment == environment.isPassParentEnvs
    }
    if (existing != null) return existing

    val settings = runManager.createConfiguration(configurationName(project, directory, action), type.factory)
    val options = (settings.configuration as CobaltRunConfiguration).getOptions()
    options.commandLine = commandLine
    options.workingDirectory = directory
    options.environment = LinkedHashMap(environment.envs)
    options.isPassParentEnvironment = environment.isPassParentEnvs
    runManager.setUniqueNameIfNeeded(settings)
    runManager.addConfiguration(settings)
    return settings
  }

  fun configurationName(project: Project, directory: String, action: DetectedRunAction): String =
    if (directory == project.basePath) action.label
    else CobaltRunBundle.message("configuration.name.in.directory", action.label, PathUtil.getFileName(directory))
}

/** Adds configurations for the detected project files, so that the Run button of the main toolbar works in a new project. */
internal class CobaltRunStartupActivity : ProjectActivity {
  override suspend fun execute(project: Project) {
    val properties = PropertiesComponent.getInstance(project)
    if (properties.getBoolean(INITIALIZED_KEY)) return

    val runManager = RunManager.getInstanceAsync(project)
    if (runManager.allSettings.isNotEmpty()) return
    val roots = readAction { CobaltProjectDetector.workspaceDirs(project) }
    val actions = withContext(Dispatchers.IO) {
      CobaltProjectDetector.findProjectDirs(roots).flatMap { directory -> CobaltProjectDetector.detectMainActions(directory).map { directory to it } }
    }.take(MAX_INITIAL_CONFIGURATIONS)
    if (actions.isEmpty()) return

    withContext(Dispatchers.EDT) {
      val added = actions.map { (directory, action) -> CobaltRunConfigurations.findOrAdd(project, directory, action) }
      if (runManager.selectedConfiguration == null) runManager.selectedConfiguration = added.first()
      // The user can delete these configurations. They must not come back.
      properties.setValue(INITIALIZED_KEY, true)
    }
  }
}

/** Adds the Run action to the context menu of a project file such as `Cargo.toml` or `package.json`. */
internal class CobaltRunConfigurationProducer : LazyRunConfigurationProducer<CobaltRunConfiguration>() {
  override fun getConfigurationFactory(): ConfigurationFactory = runConfigurationType<CobaltRunConfigurationType>().factory

  override fun setupConfigurationFromContext(
    configuration: CobaltRunConfiguration,
    context: ConfigurationContext,
    sourceElement: Ref<PsiElement>,
  ): Boolean {
    val (directory, action) = findAction(context) ?: return false
    configuration.name = CobaltRunConfigurations.configurationName(context.project, directory, action)
    configuration.getOptions().commandLine = action.commandLine
    configuration.getOptions().workingDirectory = directory
    return true
  }

  override fun isConfigurationFromContext(configuration: CobaltRunConfiguration, context: ConfigurationContext): Boolean {
    val (directory, action) = findAction(context) ?: return false
    val options = configuration.getOptions()
    return options.commandLine == action.commandLine && options.workingDirectory == directory
  }

  private fun findAction(context: ConfigurationContext): Pair<String, DetectedRunAction>? {
    val file = context.location?.virtualFile ?: return null
    val directory = file.parent?.takeIf { file.isInLocalFileSystem }?.path ?: return null
    if (file.name !in CobaltProjectDetector.MANIFESTS) return null
    val action = CobaltProjectDetector.detectMainActions(directory).firstOrNull { it.manifest == file.name } ?: return null
    return directory to action
  }
}
