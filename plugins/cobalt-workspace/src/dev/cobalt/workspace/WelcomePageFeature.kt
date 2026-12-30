package dev.cobalt.workspace

import com.intellij.icons.AllIcons
import com.intellij.ide.RecentProjectListActionProvider
import com.intellij.ide.RecentProjectsManager
import com.intellij.ide.ReopenProjectAction
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.wm.ex.WelcomeScreenProjectProvider
import com.intellij.platform.ide.nonModalWelcomeScreen.rightTab.WelcomeScreenFeatureUI
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.panels.HorizontalLayout
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JPanel
import kotlin.io.path.invariantSeparatorsPathString

private const val MAX_RECENT_PROJECTS = 8
private const val MAX_PATH_LENGTH = 60
private const val ROW_GAP = 8
private const val COLUMN_GAP = 64

/** With the place of the platform's own welcome screen, a project opens in one more window and the welcome window stays. */
private const val WELCOME_PAGE_PLACE = "CobaltWelcomePage"

/** The welcome page of a window without a project: the ways to start and the recent projects. */
internal class WelcomePageFeature : WelcomeScreenFeatureUI() {
  override val featureKey: String = "cobalt.welcome.page"
  override val icon: Icon = AllIcons.General.Home
  override val isAlwaysAvailable: Boolean = true

  override suspend fun createContent(project: Project): Content {
    val lifetime = Disposer.newDisposable("Cobalt welcome page")
    val recentProjects = recentProjects()
    return Content.builtOnUiThread({ createPage(recentProjects, lifetime) }, disposable = lifetime)
  }
}

private fun recentProjects(): List<ReopenProjectAction> {
  // The platform hides the project of the welcome window from this list only after it opened.
  val welcomePath = WelcomeScreenProjectProvider.getWelcomeScreenProjectPath()?.invariantSeparatorsPathString
  return RecentProjectListActionProvider.getInstance().getActions()
    .filterIsInstance<ReopenProjectAction>()
    .filter { it.projectPath != welcomePath }
    .take(MAX_RECENT_PROJECTS)
}

private fun createPage(recentProjects: List<ReopenProjectAction>, lifetime: Disposable): JComponent {
  val start = column("welcome.start")
  addStartLink(start, "welcome.start.new", AllIcons.General.Add, "NewProject")
  addStartLink(start, "welcome.start.open", AllIcons.Actions.MenuOpen, "OpenFile")
  addStartLink(start, "welcome.start.clone", AllIcons.Vcs.Branch, "Vcs.VcsClone")
  addStartLink(start, "welcome.start.workspace", AllIcons.Nodes.Folder, "Cobalt.OpenWorkspace")

  val recentList = JPanel(VerticalLayout(JBUI.scale(ROW_GAP))).apply { isOpaque = false }
  fillRecentList(recentList, recentProjects)
  // The list changes while this window is open, for example when another window opens a project.
  ApplicationManager.getApplication().messageBus.connect(lifetime)
    .subscribe(RecentProjectsManager.RECENT_PROJECTS_CHANGE_TOPIC, object : RecentProjectsManager.RecentProjectsChange {
      override fun change() {
        ApplicationManager.getApplication().executeOnPooledThread {
          val projects = recentProjects()
          ApplicationManager.getApplication().invokeLater({
            recentList.removeAll()
            fillRecentList(recentList, projects)
            recentList.revalidate()
            recentList.repaint()
          }, ModalityState.any(), { Disposer.isDisposed(lifetime) })
        }
      }
    })
  val recent = column("welcome.recent").apply { add(recentList) }

  val columns = JPanel(GridBagLayout()).apply {
    isOpaque = false
    val constraints = GridBagConstraints().apply { anchor = GridBagConstraints.NORTHWEST }
    add(start, constraints)
    constraints.insets = JBUI.insetsLeft(COLUMN_GAP)
    add(recent, constraints)
  }
  return JPanel(BorderLayout(0, JBUI.scale(24))).apply {
    isOpaque = false
    add(JBLabel(CobaltWorkspaceBundle.message("welcome.title"), JBLabel.CENTER).apply { font = JBFont.h1() }, BorderLayout.NORTH)
    add(columns, BorderLayout.CENTER)
  }
}

private fun column(titleKey: String): JPanel = JPanel(VerticalLayout(JBUI.scale(ROW_GAP))).apply {
  isOpaque = false
  add(JBLabel(CobaltWorkspaceBundle.message(titleKey)).apply { font = JBFont.h3().asBold() })
}

private fun addStartLink(column: JPanel, textKey: String, icon: Icon, actionId: String) {
  // The Java plugin has the New Project action, and the user can disable that plugin.
  val action = ActionManager.getInstance().getAction(actionId) ?: return
  column.add(ActionLink(CobaltWorkspaceBundle.message(textKey)) { perform(action, it.source as JComponent) }.apply { setIcon(icon, false) })
}

private fun fillRecentList(list: JPanel, projects: List<ReopenProjectAction>) {
  if (projects.isEmpty()) {
    list.add(secondaryLabel(CobaltWorkspaceBundle.message("welcome.recent.empty")))
    return
  }
  for (project in projects) {
    val row = JPanel(HorizontalLayout(JBUI.scale(10))).apply { isOpaque = false }
    row.add(ActionLink(project.projectDisplayName) { perform(project, it.source as JComponent) }.apply { autoHideOnDisable = false })
    project.projectPathToDisplay?.let { path ->
      row.add(secondaryLabel(StringUtil.shortenPathWithEllipsis(path, MAX_PATH_LENGTH)).apply { toolTipText = path })
    }
    list.add(row)
  }
}

private fun secondaryLabel(text: String) = JBLabel(text).apply { foreground = UIUtil.getContextHelpForeground() }

private fun perform(action: AnAction, source: JComponent) {
  ActionUtil.invokeAction(action, source, WELCOME_PAGE_PLACE, null, null)
}
