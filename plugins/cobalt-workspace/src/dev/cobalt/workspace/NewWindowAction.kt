package dev.cobalt.workspace

import com.intellij.ide.impl.ProjectUtil
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.wm.ex.WelcomeScreenProjectProvider
import com.intellij.openapi.wm.ex.getWelcomeScreenProjectProvider
import com.intellij.platform.ide.CoreUiCoroutineScopeHolder
import kotlinx.coroutines.launch

/** Opens the window with the welcome page. The platform has one folder for this window, so a second click shows the open window again. */
internal class NewWindowAction : DumbAwareAction() {
  override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

  override fun update(e: AnActionEvent) {
    val project = e.project
    e.presentation.isEnabledAndVisible = getWelcomeScreenProjectProvider() != null &&
                                         (project == null || !WelcomeScreenProjectProvider.isWelcomeScreenProject(project))
  }

  override fun actionPerformed(e: AnActionEvent) {
    val openWindow = ProjectManager.getInstance().openProjects.find(WelcomeScreenProjectProvider::isWelcomeScreenProject)
    if (openWindow != null) {
      ProjectUtil.focusProjectWindow(openWindow, true)
      return
    }
    val provider = getWelcomeScreenProjectProvider() ?: return
    service<CoreUiCoroutineScopeHolder>().coroutineScope.launch {
      WelcomeScreenProjectProvider.createOrOpenWelcomeScreenProject(provider, projectToClose = null, forceOpenInNewFrame = true)
    }
  }
}
