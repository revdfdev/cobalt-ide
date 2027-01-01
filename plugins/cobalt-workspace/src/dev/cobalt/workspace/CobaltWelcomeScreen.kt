package dev.cobalt.workspace

import com.intellij.icons.AllIcons
import com.intellij.ide.BrowserUtil
import com.intellij.ide.RecentProjectListActionProvider
import com.intellij.ide.RecentProjectsManager
import com.intellij.ide.ReopenProjectAction
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.wm.IdeFrame
import com.intellij.openapi.wm.WelcomeFrameProvider
import com.intellij.openapi.wm.WelcomeScreen
import com.intellij.openapi.wm.WelcomeScreenProvider
import com.intellij.openapi.wm.impl.welcomeScreen.WelcomeFrame
import com.intellij.ui.AppUIUtil
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBRadioButton
import com.intellij.ui.components.panels.HorizontalLayout
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.ui.scale.ScaleContext
import com.intellij.util.ui.JBFont
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import javax.swing.ButtonGroup
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JFrame
import javax.swing.JPanel
import javax.swing.JRootPane

private const val REPOSITORY_URL = "https://github.com/revdfdev/cobalt-ide"
private const val AUTHOR_URL = "https://github.com/revdfdev"
private const val MAX_RECENT_PROJECTS = 8
private const val MAX_PATH_LENGTH = 60
private const val LOGO_SIZE = 64
private const val ROW_GAP = 8
private const val COLUMN_GAP = 64
private const val FRAME_WIDTH = 900
private const val FRAME_HEIGHT = 580

/** The place of the actions that the welcome window starts. */
private const val WELCOME_PLACE = "CobaltWelcome"

/** Puts the Cobalt welcome window in the place of the platform's welcome frame. */
internal class CobaltWelcomeFrameProvider : WelcomeFrameProvider {
  override fun createFrame(): IdeFrame = WelcomeFrame()
}

/** Gives [WelcomeFrame] its content: the Cobalt welcome screen. */
internal class CobaltWelcomeScreenProvider : WelcomeScreenProvider {
  override fun createWelcomeScreen(rootPane: JRootPane): WelcomeScreen = CobaltWelcomeScreen()

  override fun isAvailable(): Boolean = true
}

/** The window without a project: the ways to start, the recent projects, and the Cobalt project on GitHub. */
private class CobaltWelcomeScreen : WelcomeScreen {
  private val lifetime = Disposer.newDisposable("Cobalt welcome screen")
  private val panel = createPage()

  override fun getWelcomePanel(): JComponent = panel

  override fun setupFrame(frame: JFrame) {
    frame.size = JBUI.size(FRAME_WIDTH, FRAME_HEIGHT)
    frame.setLocationRelativeTo(null)
  }

  override fun dispose() {
    Disposer.dispose(lifetime)
  }

  private fun createPage(): JComponent {
    val start = column("welcome.start")
    addActionLink(start, "welcome.start.new", AllIcons.General.Add, "NewProject")
    addActionLink(start, "welcome.start.open", AllIcons.Actions.MenuOpen, "OpenFile")
    addActionLink(start, "welcome.start.clone", AllIcons.Vcs.Branch, "Vcs.VcsClone")
    addActionLink(start, "welcome.start.workspace", AllIcons.Nodes.Folder, "Cobalt.OpenWorkspace")

    val recentList = JPanel(VerticalLayout(JBUI.scale(ROW_GAP))).apply { isOpaque = false }
    fillRecentList(recentList, recentProjects())
    // The list changes while this window is open, for example when the user removes a project from it.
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

    val github = column("welcome.github")
    addBrowserLink(github, "welcome.github.star", AllIcons.Nodes.Favorite, REPOSITORY_URL)
    addBrowserLink(github, "welcome.github.fork", AllIcons.Vcs.Branch, "$REPOSITORY_URL/fork")
    addBrowserLink(github, "welcome.github.follow", AllIcons.General.User, AUTHOR_URL)
    addBrowserLink(github, "welcome.github.issue", AllIcons.General.BalloonInformation, "$REPOSITORY_URL/issues/new")

    val columns = JPanel(GridBagLayout()).apply {
      isOpaque = false
      val constraints = GridBagConstraints().apply { anchor = GridBagConstraints.NORTHWEST }
      add(start, constraints)
      constraints.insets = JBUI.insetsLeft(COLUMN_GAP)
      add(recent, constraints)
      add(github, constraints)
    }
    return JPanel(BorderLayout(0, JBUI.scale(32))).apply {
      background = UIUtil.getPanelBackground()
      border = JBUI.Borders.empty(48, 56)
      add(header(), BorderLayout.NORTH)
      add(columns, BorderLayout.CENTER)
      add(layoutChoice(), BorderLayout.SOUTH)
    }
  }
}

/** The setup question of the first start. It stays on the welcome window, so the user can switch the layout there too. */
private fun layoutChoice(): JComponent {
  val chosen = CobaltLayout.chosen()
  val hint = secondaryLabel(CobaltWorkspaceBundle.message("layout.first.start.hint")).apply { isVisible = chosen == null }
  val buttons = JPanel(HorizontalLayout(JBUI.scale(16))).apply { isOpaque = false }
  val group = ButtonGroup()
  for (layout in CobaltLayout.entries) {
    val button = JBRadioButton(CobaltWorkspaceBundle.message(layout.textKey), layout == chosen).apply {
      isOpaque = false
      addActionListener {
        CobaltLayout.choose(layout)
        hint.isVisible = false
      }
    }
    group.add(button)
    buttons.add(button)
  }
  return JPanel(VerticalLayout(JBUI.scale(ROW_GAP))).apply {
    isOpaque = false
    add(JBLabel(CobaltWorkspaceBundle.message("layout.question")).apply { font = JBFont.h3().asBold() })
    add(buttons)
    add(hint)
  }
}

private fun header(): JComponent {
  val titles = JPanel(VerticalLayout(JBUI.scale(4))).apply {
    isOpaque = false
    add(JBLabel(CobaltWorkspaceBundle.message("welcome.title")).apply { font = JBFont.h1().asBold() })
    add(secondaryLabel(ApplicationInfo.getInstance().fullVersion))
  }
  return JPanel(HorizontalLayout(JBUI.scale(16))).apply {
    isOpaque = false
    AppUIUtil.loadApplicationIcon(ScaleContext.create(), LOGO_SIZE)?.let { add(JBLabel(it)) }
    add(titles)
  }
}

private fun recentProjects(): List<ReopenProjectAction> =
  RecentProjectListActionProvider.getInstance().getActions()
    .filterIsInstance<ReopenProjectAction>()
    .take(MAX_RECENT_PROJECTS)

private fun column(titleKey: String): JPanel = JPanel(VerticalLayout(JBUI.scale(ROW_GAP))).apply {
  isOpaque = false
  add(JBLabel(CobaltWorkspaceBundle.message(titleKey)).apply { font = JBFont.h3().asBold() })
}

private fun addActionLink(column: JPanel, textKey: String, icon: Icon, actionId: String) {
  // A plugin that the user disabled does not register its action, for example the Git plugin and its Clone action.
  val action = ActionManager.getInstance().getAction(actionId) ?: return
  column.add(ActionLink(CobaltWorkspaceBundle.message(textKey)) { perform(action, it.source as JComponent) }.apply { setIcon(icon, false) })
}

private fun addBrowserLink(column: JPanel, textKey: String, icon: Icon, url: String) {
  column.add(ActionLink(CobaltWorkspaceBundle.message(textKey)) { BrowserUtil.browse(url) }.apply {
    setIcon(icon, false)
    toolTipText = url
  })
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
  ActionUtil.invokeAction(action, source, WELCOME_PLACE, null, null)
}
