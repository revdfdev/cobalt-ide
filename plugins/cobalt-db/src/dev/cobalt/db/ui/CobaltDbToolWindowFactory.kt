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
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.content.ContentFactory
import com.intellij.ui.table.JBTable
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
import dev.cobalt.db.model.DbQueryResult
import dev.cobalt.db.store.DbConnectionStore
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.ListCellRenderer
import javax.swing.SwingUtilities
import javax.swing.table.DefaultTableModel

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
  private val queryRequestSeq = AtomicInteger(0)
  private val connectionModel = DefaultListModel<DbConnectionConfig>()
  private val connectionList = JBList(connectionModel)
  private val itemsModel = DefaultListModel<String>()
  private val itemsList = JBList(itemsModel)

  private val queryArea = JBTextArea(5, 40).apply {
    lineWrap = true
    wrapStyleWord = true
  }
  private val tableModel = DefaultTableModel()
  private val resultTable = JBTable(tableModel).apply {
    autoResizeMode = JBTable.AUTO_RESIZE_OFF
  }
  private val textArea = JBTextArea().apply {
    isEditable = false
    lineWrap = true
  }
  private val statusLabel = JBLabel(CobaltDbBundle.message("db.toolwindow.status.idle"))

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
        if (queryArea.text.isBlank()) {
          queryArea.text = cfg.kind.sampleQuery
        }
        loadItems(cfg)
      }
    }

    itemsList.addMouseListener(object : MouseAdapter() {
      override fun mouseClicked(e: MouseEvent) {
        if (e.clickCount == 2) {
          val cfg = connectionList.selectedValue ?: return
          val item = itemsList.selectedValue ?: return
          queryArea.text = clientFor(cfg.kind).defaultQueryForItem(cfg, item)
          runQuery()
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
      secondComponent = JBScrollPane(itemsList)
    }

    queryArea.addKeyListener(object : KeyAdapter() {
      override fun keyPressed(e: KeyEvent) {
        if (e.keyCode == KeyEvent.VK_ENTER && e.isControlDown) {
          e.consume()
          runQuery()
        }
      }
    })

    val runBar = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 4, 2)).apply {
      add(JButton(CobaltDbBundle.message("db.toolwindow.run")).apply { addActionListener { runQuery() } })
      add(statusLabel)
    }

    val tabs = JBTabbedPane().apply {
      addTab(CobaltDbBundle.message("db.toolwindow.tab.grid"), JBScrollPane(resultTable))
      addTab(CobaltDbBundle.message("db.toolwindow.tab.text"), JBScrollPane(textArea))
    }

    val rightSplit = JBSplitter(true, 0.35f).apply {
      firstComponent = JBPanel<JBPanel<*>>(BorderLayout(0, 4)).apply {
        add(JBScrollPane(queryArea), BorderLayout.CENTER)
        add(runBar, BorderLayout.SOUTH)
      }
      secondComponent = tabs
    }

    val mainSplit = JBSplitter(true, 0.4f).apply {
      firstComponent = leftSplit
      secondComponent = rightSplit
    }
    add(mainSplit, BorderLayout.CENTER)

    reloadConnections()
  }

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
        SwingUtilities.invokeLater {
          itemsModel.clear()
          reloadConnections()
        }
      }
    }
  }

  private fun loadItems(config: DbConnectionConfig) {
    val reqId = itemsRequestSeq.incrementAndGet()
    statusLabel.text = CobaltDbBundle.message("db.toolwindow.status.running")
    ApplicationManager.getApplication().executeOnPooledThread {
      try {
        val password = store.getPassword(config.id)
        val items = clientFor(config.kind).listItems(config, password)
        SwingUtilities.invokeLater {
          if (itemsRequestSeq.get() != reqId) return@invokeLater
          itemsModel.clear()
          items.forEach(itemsModel::addElement)
          statusLabel.text = CobaltDbBundle.message("db.toolwindow.status.result", items.size, 0)
        }
      } catch (ex: Exception) {
        SwingUtilities.invokeLater {
          if (itemsRequestSeq.get() != reqId) return@invokeLater
          statusLabel.text = CobaltDbBundle.message("db.toolwindow.status.error", ex.message ?: ex.javaClass.simpleName)
        }
      }
    }
  }

  private fun runQuery() {
    val config = connectionList.selectedValue ?: run {
      statusLabel.text = CobaltDbBundle.message("db.toolwindow.no.connection")
      return
    }
    val query = queryArea.text.trim()
    if (query.isEmpty()) return
    val reqId = queryRequestSeq.incrementAndGet()
    statusLabel.text = CobaltDbBundle.message("db.toolwindow.status.running")
    ApplicationManager.getApplication().executeOnPooledThread {
      try {
        val password = store.getPassword(config.id)
        val result = clientFor(config.kind).execute(config, password, query)
        SwingUtilities.invokeLater {
          if (queryRequestSeq.get() != reqId) return@invokeLater
          applyResult(result)
        }
      } catch (ex: Exception) {
        val msg = ex.message ?: ex.javaClass.simpleName
        SwingUtilities.invokeLater {
          if (queryRequestSeq.get() != reqId) return@invokeLater
          statusLabel.text = CobaltDbBundle.message("db.toolwindow.status.error", msg)
          textArea.text = msg
        }
      }
    }
  }

  private fun applyResult(result: DbQueryResult) {
    tableModel.setDataVector(
      result.rows.map { it.toTypedArray() }.toTypedArray(),
      result.columns.toTypedArray(),
    )
    textArea.text = result.rawText ?: buildString {
      appendLine(result.columns.joinToString("\t"))
      result.rows.forEach { appendLine(it.joinToString("\t")) }
    }
    statusLabel.text = CobaltDbBundle.message("db.toolwindow.status.result", result.rows.size, result.elapsedMs)
  }
}
