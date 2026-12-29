package dev.cobalt.db.ui

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.JBSplitter
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTabbedPane
import com.intellij.ui.content.ContentFactory
import com.intellij.util.ui.JBUI
import dev.cobalt.db.CobaltDbBundle
import dev.cobalt.db.client.ClickHouseHttpClient
import dev.cobalt.db.client.ElasticsearchHttpClient
import dev.cobalt.db.client.MongoWireClient
import dev.cobalt.db.client.MysqlWireClient
import dev.cobalt.db.client.PostgresWireClient
import dev.cobalt.db.client.RedisRespClient
import dev.cobalt.db.client.ScyllaCqlClient
import dev.cobalt.db.client.SqliteDbClient
import dev.cobalt.db.client.TypesenseHttpClient
import dev.cobalt.db.model.DbClient
import dev.cobalt.db.model.DbConnectionConfig
import dev.cobalt.db.model.DbKind
import dev.cobalt.db.store.DbConnectionStore
import dev.cobalt.db.store.DbQueryStore
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.ListCellRenderer
import javax.swing.SwingUtilities

class CobaltDbToolWindowFactory : ToolWindowFactory, DumbAware {
  override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
    val panel = CobaltDbPanel(project)
    val content = ContentFactory.getInstance().createContent(panel, "", false)
    toolWindow.contentManager.addContent(content)
  }
}

private fun clientFor(kind: DbKind): DbClient = when (kind) {
  DbKind.SQLITE -> SqliteDbClient()
  DbKind.POSTGRES -> PostgresWireClient()
  DbKind.MYSQL -> MysqlWireClient()
  DbKind.MONGODB -> MongoWireClient()
  DbKind.REDIS -> RedisRespClient()
  DbKind.CLICKHOUSE -> ClickHouseHttpClient()
  DbKind.SCYLLA -> ScyllaCqlClient()
  DbKind.TYPESENSE -> TypesenseHttpClient()
  DbKind.ELASTICSEARCH -> ElasticsearchHttpClient()
}

private class CobaltDbPanel(private val project: Project) : JBPanel<CobaltDbPanel>(BorderLayout()) {
  private val store = DbConnectionStore.getInstance()
  private val itemsRequestSeq = AtomicInteger(0)
  private val connectionModel = DefaultListModel<DbConnectionConfig>()
  private val connectionList = JBList(connectionModel)
  private val itemsModel = DefaultListModel<String>()
  private val itemsList = JBList(itemsModel)
  private val queryTabs = JBTabbedPane()
  private val sidebarStatus = JBLabel(CobaltDbBundle.message("db.toolwindow.status.idle"))
  private val tabNumbers = HashMap<QueryTabPanel, Int>()
  private var tabCounter = 0

  init {
    border = JBUI.Borders.empty(6)

    connectionList.cellRenderer = ListCellRenderer { _, value, _, isSelected, _ ->
      JBLabel("${value.name}  [${value.kind.displayName}]").apply {
        border = JBUI.Borders.empty(3, 6)
        isOpaque = isSelected
        if (isSelected) {
          background = connectionList.selectionBackground
          foreground = connectionList.selectionForeground
        }
      }
    }
    connectionList.addListSelectionListener { e ->
      if (!e.valueIsAdjusting) {
        val cfg = connectionList.selectedValue ?: return@addListSelectionListener
        activeTab()?.takeIf { it.isUnused }?.let { openInTab(it, cfg, cfg.kind.sampleQuery) }
        loadItems(cfg)
      }
    }

    itemsList.addMouseListener(object : MouseAdapter() {
      override fun mouseClicked(e: MouseEvent) {
        if (e.clickCount == 2) {
          val cfg = connectionList.selectedValue ?: return
          val item = itemsList.selectedValue ?: return
          openQuery(cfg, clientFor(cfg.kind).defaultQueryForItem(cfg, item), autoRun = true)
        }
      }
    })

    val connButtons = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 4, 0)).apply {
      add(JButton(CobaltDbBundle.message("db.toolwindow.add")).apply { addActionListener { addConnection() } })
      add(JButton(CobaltDbBundle.message("db.toolwindow.edit")).apply { addActionListener { editConnection() } })
      add(JButton(CobaltDbBundle.message("db.toolwindow.delete")).apply { addActionListener { deleteConnection() } })
      add(JButton(CobaltDbBundle.message("db.toolwindow.refresh")).apply {
        addActionListener { connectionList.selectedValue?.let(::loadItems) }
      })
    }

    val connTop = JBPanel<JBPanel<*>>(BorderLayout(0, 4)).apply {
      add(JBLabel(CobaltDbBundle.message("db.toolwindow.connections")), BorderLayout.NORTH)
      add(connButtons, BorderLayout.CENTER)
    }

    val leftSplit = JBSplitter(true, 0.45f).apply {
      firstComponent = JBPanel<JBPanel<*>>(BorderLayout(0, 4)).apply {
        add(connTop, BorderLayout.NORTH)
        add(JBScrollPane(connectionList), BorderLayout.CENTER)
      }
      secondComponent = JBPanel<JBPanel<*>>(BorderLayout(0, 2)).apply {
        add(JBScrollPane(itemsList), BorderLayout.CENTER)
        add(sidebarStatus, BorderLayout.SOUTH)
      }
    }

    val tabBar = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 4, 2)).apply {
      add(JButton(CobaltDbBundle.message("db.query.tab.new")).apply { addActionListener { addQueryTab() } })
      add(JButton(CobaltDbBundle.message("db.query.tab.close")).apply { addActionListener { closeActiveTab() } })
    }

    val rightPanel = JBPanel<JBPanel<*>>(BorderLayout(0, 2)).apply {
      add(tabBar, BorderLayout.NORTH)
      add(queryTabs, BorderLayout.CENTER)
    }

    val mainSplit = JBSplitter(true, 0.36f).apply {
      firstComponent = leftSplit
      secondComponent = rightPanel
    }
    add(mainSplit, BorderLayout.CENTER)

    addQueryTab()
    reloadConnections()
  }

  private fun addQueryTab(): QueryTabPanel {
    tabCounter++
    val panel = QueryTabPanel(project, ::clientFor) { connection, text -> openQuery(connection, text) }
    tabNumbers[panel] = tabCounter
    queryTabs.addTab(CobaltDbBundle.message("db.query.tab.title", tabCounter), panel)
    queryTabs.selectedComponent = panel
    connectionList.selectedValue?.let { openInTab(panel, it, it.kind.sampleQuery) }
    return panel
  }

  /** Opens a new tab when the active tab is in use, so the text of the user stays. */
  private fun openQuery(connection: DbConnectionConfig, text: String, autoRun: Boolean = false) {
    openInTab(activeTab()?.takeIf { it.isUnused } ?: addQueryTab(), connection, text, autoRun)
  }

  private fun openInTab(tab: QueryTabPanel, connection: DbConnectionConfig, text: String, autoRun: Boolean = false) {
    val title = CobaltDbBundle.message("db.query.tab.title.connection", tabNumbers.getValue(tab), connection.name)
    queryTabs.setTitleAt(queryTabs.indexOfComponent(tab), title)
    tab.open(connection, text, autoRun)
  }

  private fun closeActiveTab() {
    if (queryTabs.tabCount <= 1) return
    val idx = queryTabs.selectedIndex
    if (idx >= 0) {
      activeTab()?.let(tabNumbers::remove)
      queryTabs.removeTabAt(idx)
    }
  }

  private fun activeTab(): QueryTabPanel? = queryTabs.selectedComponent as? QueryTabPanel

  private fun reloadConnections(selectId: String? = null) {
    connectionModel.clear()
    val all = store.listConnections()
    all.forEach(connectionModel::addElement)
    val idx = if (selectId != null) all.indexOfFirst { it.id == selectId } else 0
    if (idx in all.indices) {
      connectionList.selectedIndex = idx
    }
  }

  private fun addConnection() {
    val dialog = DbConnectionDialog(project)
    if (dialog.showAndGet()) {
      val cfg = dialog.toConfig()
      val password = dialog.password()
      ApplicationManager.getApplication().executeOnPooledThread {
        val savedId = store.saveConnection(cfg, password)
        SwingUtilities.invokeLater { reloadConnections(savedId) }
      }
    }
  }

  private fun editConnection() {
    val current = connectionList.selectedValue ?: return
    ApplicationManager.getApplication().executeOnPooledThread {
      val currentPassword = store.getPassword(current.id)
      SwingUtilities.invokeLater {
        val dialog = DbConnectionDialog(project, current, currentPassword)
        if (dialog.showAndGet()) {
          val updated = dialog.toConfig()
          val password = dialog.password()
          ApplicationManager.getApplication().executeOnPooledThread {
            store.saveConnection(updated, password)
            SwingUtilities.invokeLater { reloadConnections(updated.id) }
          }
        }
      }
    }
  }

  private fun deleteConnection() {
    val current = connectionList.selectedValue ?: return
    val answer = Messages.showYesNoDialog(
      project,
      CobaltDbBundle.message("db.toolwindow.confirm.delete", current.name),
      CobaltDbBundle.message("db.toolwindow.confirm.delete.title"),
      Messages.getQuestionIcon(),
    )
    if (answer == Messages.YES) {
      ApplicationManager.getApplication().executeOnPooledThread {
        store.deleteConnection(current.id)
        DbQueryStore.getInstance().clearHistory(current.id)
        SwingUtilities.invokeLater {
          itemsModel.clear()
          reloadConnections()
        }
      }
    }
  }

  private fun loadItems(config: DbConnectionConfig) {
    val reqId = itemsRequestSeq.incrementAndGet()
    sidebarStatus.text = CobaltDbBundle.message("db.toolwindow.status.running")
    ApplicationManager.getApplication().executeOnPooledThread {
      try {
        val password = store.getPassword(config.id)
        val items = clientFor(config.kind).listItems(config, password)
        SwingUtilities.invokeLater {
          if (itemsRequestSeq.get() != reqId) return@invokeLater
          itemsModel.clear()
          items.forEach(itemsModel::addElement)
          sidebarStatus.text = CobaltDbBundle.message("db.toolwindow.status.result", items.size, 0)
        }
      } catch (ex: Exception) {
        SwingUtilities.invokeLater {
          if (itemsRequestSeq.get() != reqId) return@invokeLater
          sidebarStatus.text = CobaltDbBundle.message("db.toolwindow.status.error", ex.message ?: ex.javaClass.simpleName)
        }
      }
    }
  }
}
