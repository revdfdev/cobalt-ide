package dev.cobalt.vscode.ui

import com.google.gson.JsonElement
import com.intellij.icons.AllIcons
import com.intellij.ide.ActivityTracker
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionGroup
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionToolbar
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.Presentation
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.actionSystem.Toggleable
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.actionSystem.ex.CustomComponentAction
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.DumbAwareToggleAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.IconLoader
import com.intellij.openapi.util.NlsSafe
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.ex.ToolWindowEx
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBPanelWithEmptyText
import com.intellij.ui.content.ContentFactory
import com.intellij.util.ui.GraphicsUtil
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.cobalt.vscode.CobaltVsCodeBundle
import dev.cobalt.vscode.exthost.ExtensionCommand
import dev.cobalt.vscode.exthost.MenuEntry
import dev.cobalt.vscode.host.HostState
import dev.cobalt.vscode.host.SideBar
import dev.cobalt.vscode.host.SideBarTab
import dev.cobalt.vscode.host.VsCodeHostService
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.event.HierarchyEvent
import java.util.concurrent.ConcurrentHashMap
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.plaf.basic.BasicButtonUI

private const val TITLE_MENU = "view/title"
private const val TOOLBAR_PLACE = "CobaltSecondarySideBar"
private const val EMPTY_CARD = "empty"

/** Shows the views of the extensions as tabs, like the secondary side bar of VS Code. */
internal class SecondarySideBarFactory : ToolWindowFactory, DumbAware {
  override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
    val panel = SecondarySideBarPanel(project, toolWindow)
    val content = ContentFactory.getInstance().createContent(panel, "", false)
    Disposer.register(content, panel)
    toolWindow.contentManager.addContent(content)
    // The side bar has its own title with the tabs and the buttons.
    (toolWindow as? ToolWindowEx)?.decorator?.isHeaderVisible = false
  }
}

private class SecondarySideBarPanel(private val project: Project, private val toolWindow: ToolWindow) : JBPanel<SecondarySideBarPanel>(BorderLayout()), SideBar, Disposable {
  private val service = VsCodeHostService.getInstance(project)
  private val cards = CardLayout()
  private val views = JBPanel<JBPanel<*>>(cards)
  private val emptyView = JBPanelWithEmptyText()
  private val statusViews = HashMap<String, JBPanelWithEmptyText>()
  private val pages = HashMap<String, WebviewPage>()
  @Volatile
  private var tabs = emptyList<SideBarTab>()
  @Volatile
  private var selected: SideBarTab? = null
  private var visibleTab: SideBarTab? = null
  private var tabActions = emptyMap<SideBarTab, AnAction>()
  /** The toolbar compares the actions, so each entry keeps its action. */
  private val titleActions = ConcurrentHashMap<Pair<String, MenuEntry>, AnAction>()

  init {
    val tabToolbar = createToolbar(TabGroup())
    val buttonToolbar = createToolbar(ButtonGroup())
    add(JBPanel<JBPanel<*>>(BorderLayout()).apply {
      border = JBUI.Borders.empty(2, 4)
      add(tabToolbar.component, BorderLayout.CENTER)
      add(buttonToolbar.component, BorderLayout.EAST)
    }, BorderLayout.NORTH)
    add(views, BorderLayout.CENTER)
    emptyView.emptyText.text = CobaltVsCodeBundle.message("vscode.sidebar.empty")
    emptyView.emptyText.appendLine(CobaltVsCodeBundle.message("vscode.sidebar.empty.link"), SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES) {
      ToolWindowManager.getInstance(project).getToolWindow("VSIX Extensions")?.activate(null)
    }
    views.add(emptyView, EMPTY_CARD)
    addHierarchyListener { event -> if (event.changeFlags and HierarchyEvent.SHOWING_CHANGED.toLong() != 0L) update() }
    service.sideBar = this
    update()
  }

  private fun createToolbar(group: ActionGroup): ActionToolbar =
    ActionManager.getInstance().createActionToolbar(TOOLBAR_PLACE, group, true).apply {
      targetComponent = this@SecondarySideBarPanel
      component.isOpaque = false
      component.border = JBUI.Borders.empty(3, 0)
    }

  /** A browser needs much memory, so a view gets its page when the user looks at it for the first time. */
  override fun update() {
    if (project.isDisposed) return
    tabs = service.tabs()
    tabActions = tabs.associateWith { tabActions[it] ?: TabAction(it) }
    val tab = tabs.find { it.key == selected?.key } ?: tabs.firstOrNull()
    selected = tab
    val shownTab = tab?.takeIf { isShowing }
    if (visibleTab?.key != shownTab?.key) {
      visibleTab?.let { service.setViewVisible(it, false) }
      visibleTab = shownTab
      shownTab?.let { service.setViewVisible(it, true) }
    }
    if (tab == null) cards.show(views, EMPTY_CARD) else if (shownTab != null) showCard(shownTab)
    ActivityTracker.getInstance().inc()
  }

  private fun showCard(tab: SideBarTab) {
    val page = pages[tab.key] ?: service.viewPage(tab).takeIf { service.state(tab.extensionId) !is HostState.Failed }?.also {
      pages[tab.key] = it
      views.add(it, pageCard(tab.key))
    }
    if (page != null) {
      cards.show(views, pageCard(tab.key))
      return
    }
    val status = statusViews.getOrPut(tab.key) { JBPanelWithEmptyText().also { views.add(it, statusCard(tab.key)) } }
    val state = service.state(tab.extensionId)
    status.emptyText.clear()
    if (state is HostState.Failed) {
      status.emptyText.appendLine(CobaltVsCodeBundle.message("vscode.status.failed", tab.title, state.reason))
      status.emptyText.appendLine(CobaltVsCodeBundle.message("vscode.sidebar.start"), SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES) { service.restart(tab.extensionId) }
    }
    else status.emptyText.appendLine(CobaltVsCodeBundle.message("vscode.sidebar.starting", tab.title))
    cards.show(views, statusCard(tab.key))
  }

  override fun select(extensionId: String, viewId: String, takesFocus: Boolean) {
    tabs = service.tabs()
    selected = tabs.find { it.extensionId == extensionId && it.view.id == viewId } ?: selected
    update()
    if (takesFocus) selected?.let { pages[it.key]?.focusPage() }
  }

  /** The session disposes the pages itself. */
  override fun closePage(extensionId: String) {
    for (key in pages.keys.filter { it.startsWith("$extensionId/") }) views.remove(pages.remove(key))
    update()
  }

  override fun dispose() {
    service.sideBar = null
  }

  private val SideBarTab.key: String get() = "$extensionId/${view.id}"
  private fun pageCard(key: String) = "page:$key"
  private fun statusCard(key: String) = "status:$key"

  private inner class TabGroup : ActionGroup(), DumbAware {
    override fun getActionUpdateThread() = ActionUpdateThread.EDT
    override fun getChildren(e: AnActionEvent?): Array<AnAction> = tabActions.values.toTypedArray()
  }

  private inner class TabAction(private val tab: SideBarTab) : DumbAwareToggleAction(tab.title), CustomComponentAction {
    override fun getActionUpdateThread() = ActionUpdateThread.EDT
    override fun isSelected(e: AnActionEvent): Boolean = selected?.key == tab.key

    override fun setSelected(e: AnActionEvent, state: Boolean) = open()
    override fun createCustomComponent(presentation: Presentation, place: String): JComponent = TabButton(tab.title) { open() }

    override fun updateCustomComponent(component: JComponent, presentation: Presentation) {
      (component as TabButton).isSelected = Toggleable.isSelected(presentation)
    }

    private fun open() = select(tab.extensionId, tab.view.id, takesFocus = true)
  }

  /** The buttons of the view, then the ones of the side bar. */
  private inner class ButtonGroup : ActionGroup(), DumbAware {
    private val maximize = MaximizeAction()
    private val close = CloseAction()
    private val more = MoreGroup()

    override fun getActionUpdateThread() = ActionUpdateThread.EDT

    override fun getChildren(e: AnActionEvent?): Array<AnAction> {
      val tab = selected
      val entries = tab?.let { availableEntries(it, TITLE_MENU) }.orEmpty()
      val buttons = entries.filter { it.isButton }.mapNotNull { titleAction(tab!!, it) }
      val moreButton = listOfNotNull(more.takeIf { entries.any { !it.isButton } })
      val separator = if (buttons.isEmpty() && moreButton.isEmpty()) emptyList() else listOf(Separator.getInstance())
      return (buttons + moreButton + separator + maximize + close).toTypedArray()
    }
  }

  private inner class MoreGroup : ActionGroup(CobaltVsCodeBundle.message("vscode.sidebar.more"), null, AllIcons.Actions.MoreHorizontal), DumbAware {
    init {
      templatePresentation.isPopupGroup = true
      templatePresentation.putClientProperty(ActionUtil.HIDE_DROPDOWN_ICON, true)
    }

    override fun getChildren(e: AnActionEvent?): Array<AnAction> {
      val tab = selected ?: return emptyArray()
      return withSeparators(tab, availableEntries(tab, TITLE_MENU).filter { !it.isButton })
    }
  }

  private inner class SubmenuGroup(private val tab: SideBarTab, private val id: String, title: String, icon: Icon?) : ActionGroup(title, null, icon), DumbAware {
    init {
      templatePresentation.isPopupGroup = true
      templatePresentation.putClientProperty(ActionUtil.HIDE_DROPDOWN_ICON, true)
    }

    override fun getChildren(e: AnActionEvent?): Array<AnAction> = withSeparators(tab, availableEntries(tab, id))
  }

  private inner class CommandAction(private val tab: SideBarTab, private val command: ExtensionCommand) :
    DumbAwareAction(command.shortTitle, null, command.icon?.let(::codicon)) {
    override fun getActionUpdateThread() = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
      e.presentation.isEnabled = command.enablement.matches { service.context(tab, it) }
      if (e.isFromActionToolbar && e.presentation.icon == null) e.presentation.putClientProperty(ActionUtil.SHOW_TEXT_IN_TOOLBAR, true)
    }

    override fun actionPerformed(e: AnActionEvent) = service.runCommand(tab.extensionId, command)
  }

  private fun availableEntries(tab: SideBarTab, menuId: String): List<MenuEntry> {
    val context: (String) -> JsonElement? = { service.context(tab, it) }
    return service.description(tab.extensionId)?.menu(menuId).orEmpty().filter { it.isAvailable(context) }
  }

  private fun withSeparators(tab: SideBarTab, entries: List<MenuEntry>): Array<AnAction> =
    entries.groupBy { it.group }.values.map { group -> group.mapNotNull { titleAction(tab, it) } }.filter { it.isNotEmpty() }
      .flatMapIndexed { index, actions -> if (index == 0) actions else listOf(Separator.getInstance()) + actions }.toTypedArray()

  private fun titleAction(tab: SideBarTab, entry: MenuEntry): AnAction? {
    titleActions[tab.key to entry]?.let { return it }
    val description = service.description(tab.extensionId) ?: return null
    val action = if (entry.submenuId != null) description.submenu(entry.submenuId)?.let { SubmenuGroup(tab, entry.submenuId, it.title, it.icon?.let(::codicon)) }
    else entry.commandId?.let(description::command)?.let { CommandAction(tab, it) }
    return action?.also { titleActions[tab.key to entry] = it }
  }

  private inner class MaximizeAction : DumbAwareAction() {
    override fun getActionUpdateThread() = ActionUpdateThread.EDT

    override fun update(e: AnActionEvent) {
      val isMaximized = ToolWindowManager.getInstance(project).isMaximized(toolWindow)
      e.presentation.text = CobaltVsCodeBundle.message(if (isMaximized) "vscode.sidebar.restore" else "vscode.sidebar.maximize")
      e.presentation.icon = sideBarIcon(if (isMaximized) "sideBarRestore" else "sideBarMaximize")
    }

    override fun actionPerformed(e: AnActionEvent) {
      val manager = ToolWindowManager.getInstance(project)
      manager.setMaximized(toolWindow, !manager.isMaximized(toolWindow))
    }
  }

  private inner class CloseAction : DumbAwareAction(CobaltVsCodeBundle.message("vscode.sidebar.close"), null, sideBarIcon("sideBarClose")) {
    override fun getActionUpdateThread() = ActionUpdateThread.EDT
    override fun actionPerformed(e: AnActionEvent) = toolWindow.hide()
  }
}

/** The name of a view on a rounded background, as in VS Code. */
private class TabButton(title: @NlsSafe String, onClick: () -> Unit) : JButton(title) {
  init {
    isOpaque = false
    isContentAreaFilled = false
    isRolloverEnabled = true
    addActionListener { onClick() }
  }

  /** The button of the theme has a frame and a minimum width. */
  override fun updateUI() {
    setUI(BasicButtonUI())
    border = JBUI.Borders.empty(4, 9)
    font = JBUI.Fonts.label()
  }

  override fun paintComponent(graphics: Graphics) {
    val isActive = isSelected || model.isRollover || isFocusOwner
    foreground = if (isActive) UIUtil.getLabelForeground() else UIUtil.getContextHelpForeground()
    if (isSelected || isFocusOwner) {
      val copy = graphics.create() as Graphics2D
      GraphicsUtil.setupAAPainting(copy)
      copy.color = if (isFocusOwner) JBUI.CurrentTheme.ActionButton.pressedBackground() else JBUI.CurrentTheme.ActionButton.hoverBackground()
      val arc = JBUI.scale(8)
      copy.fillRoundRect(0, 0, width, height, arc, arc)
      copy.dispose()
    }
    super.paintComponent(graphics)
  }
}

private fun sideBarIcon(name: String): Icon = IconLoader.getIcon("/icons/$name.svg", SecondarySideBarPanel::class.java)

/** The icon of the IDE for an icon name of VS Code. A button without an icon shows its text. */
private fun codicon(name: String): Icon? = when (name) {
  "add" -> AllIcons.General.Add
  "check", "check-all" -> AllIcons.Actions.Checked
  "close", "close-all" -> sideBarIcon("sideBarClose")
  "cloud-download" -> AllIcons.Actions.Download
  "comment", "comment-discussion" -> AllIcons.General.Balloon
  "copy" -> AllIcons.Actions.Copy
  "diff" -> AllIcons.Actions.Diff
  "discard" -> AllIcons.Actions.Rollback
  "edit" -> AllIcons.Actions.Edit
  "ellipsis", "kebab-vertical" -> AllIcons.Actions.MoreHorizontal
  "feedback" -> AllIcons.Actions.Report
  "filter" -> AllIcons.General.Filter
  "gear", "settings", "settings-gear" -> AllIcons.General.GearPlain
  "history" -> sideBarIcon("sideBarHistory")
  "link-external" -> AllIcons.Ide.External_link_arrow
  "new-folder" -> AllIcons.Actions.NewFolder
  "play" -> AllIcons.Actions.Execute
  "refresh", "sync" -> AllIcons.Actions.Refresh
  "search" -> AllIcons.Actions.Search
  "terminal" -> AllIcons.Debugger.Console
  "trash" -> AllIcons.Actions.GC
  else -> null
}
