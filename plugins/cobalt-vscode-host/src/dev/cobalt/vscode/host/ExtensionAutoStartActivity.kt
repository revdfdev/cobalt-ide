package dev.cobalt.vscode.host

import com.intellij.ide.trustedProjects.TrustedProjects
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.wm.ex.WelcomeScreenProjectProvider
import dev.cobalt.vscode.store.VsCodeExtensionStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Starts the installed extensions when a project opens. An extension runs code, so this needs a trusted project. */
internal class ExtensionAutoStartActivity : ProjectActivity {
  override suspend fun execute(project: Project) {
    val application = ApplicationManager.getApplication()
    if (application.isHeadlessEnvironment || application.isUnitTestMode) return
    if (WelcomeScreenProjectProvider.isWelcomeScreenProject(project) || !TrustedProjects.isProjectTrusted(project)) return
    withContext(Dispatchers.IO) {
      val service = VsCodeHostService.getInstance(project)
      for (extension in VsCodeExtensionStore.listInstalled()) {
        ensureActive()
        service.startWithProject(extension)
      }
    }
  }
}
