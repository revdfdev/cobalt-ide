package dev.cobalt.vcs

import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.content.ContentFactory
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.DefaultListModel
import javax.swing.JButton

class CobaltVcsToolWindowFactory : ToolWindowFactory, DumbAware {
  override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
    val panel = CobaltVcsPanel(project)
    val content = ContentFactory.getInstance().createContent(panel, "", false)
    toolWindow.contentManager.addContent(content)
  }
}

private class CobaltVcsPanel(private val project: Project) : JBPanel<CobaltVcsPanel>(BorderLayout(0, 8)) {
  private val listModel = DefaultListModel<WorkspaceRepo>()
  private val repoList = JBList(listModel)
  private val statusLabel = JBLabel()

  init {
    border = JBUI.Borders.empty(8)

    val header = JBPanel<JBPanel<*>>(BorderLayout()).apply {
      add(JBLabel(CobaltVcsBundle.message("vcs.toolwindow.header")), BorderLayout.WEST)
    }

    val openButton = JButton(CobaltVcsBundle.message("vcs.toolwindow.open.button")).apply {
      addActionListener { openSelected() }
    }
    val refreshButton = JButton(CobaltVcsBundle.message("vcs.toolwindow.refresh.button")).apply {
      addActionListener { refresh() }
    }
    val buttonBar = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 4, 0)).apply {
      add(openButton)
      add(refreshButton)
    }

    repoList.cellRenderer = javax.swing.ListCellRenderer { _, value, _, isSelected, _ ->
      val text = if (value.isGitRepo) {
        CobaltVcsBundle.message("vcs.toolwindow.repo.git", value.name)
      } else {
        CobaltVcsBundle.message("vcs.toolwindow.repo.plain", value.name)
      }
      JBLabel(text).apply {
        border = JBUI.Borders.empty(4, 6)
        isOpaque = isSelected
        if (isSelected) {
          background = repoList.selectionBackground
          foreground = repoList.selectionForeground
        }
      }
    }
    repoList.addMouseListener(object : MouseAdapter() {
      override fun mouseClicked(e: MouseEvent) {
        if (e.clickCount == 2) openSelected()
      }
    })

    val topPanel = JBPanel<JBPanel<*>>(BorderLayout(0, 6)).apply {
      add(header, BorderLayout.NORTH)
      add(buttonBar, BorderLayout.CENTER)
    }

    add(topPanel, BorderLayout.NORTH)
    add(JBScrollPane(repoList), BorderLayout.CENTER)
    add(statusLabel, BorderLayout.SOUTH)

    refresh()
  }

  private fun refresh() {
    listModel.clear()
    val repos = CobaltGitUiLauncher.listRepos(project)
    repos.forEach(listModel::addElement)
    if (!repos.isEmpty()) {
      repoList.selectedIndex = 0
    }
    val gitui = CobaltGitUiLauncher.findGitUi()
    statusLabel.text = if (gitui != null) {
      CobaltVcsBundle.message("vcs.gitui.found", gitui)
    } else {
      CobaltVcsBundle.message("vcs.gitui.missing")
    }
  }

  private fun openSelected() {
    val selected = repoList.selectedValue ?: CobaltGitUiLauncher.listRepos(project).firstOrNull() ?: return
    CobaltGitUiLauncher.launch(project, selected.path)
  }
}
