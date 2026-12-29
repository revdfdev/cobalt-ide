package dev.cobalt.db.ui

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.ui.JBSplitter
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTabbedPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.cobalt.db.CobaltDbBundle
import dev.cobalt.db.model.DbClient
import dev.cobalt.db.model.DbConnectionConfig
import dev.cobalt.db.model.DbKind
import dev.cobalt.db.model.DbQueryResult
import dev.cobalt.db.query.QueryRules
import dev.cobalt.db.store.DbConnectionStore
import dev.cobalt.db.store.DbQueryStore
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.Font
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.net.SocketTimeoutException
import java.net.http.HttpConnectTimeoutException
import java.net.http.HttpTimeoutException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import javax.swing.JButton
import javax.swing.JTextPane
import javax.swing.SwingUtilities
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.table.DefaultTableModel

/**
 * A query tab stays with one connection, so a new selection in the sidebar cannot send its query to a different database.
 */
internal class QueryTabPanel(
  private val project: Project,
  private val clientFactory: (DbKind) -> DbClient,
  private val openQuery: (DbConnectionConfig, String) -> Unit,
) : JBPanel<QueryTabPanel>(BorderLayout()) {
  private val store = DbConnectionStore.getInstance()
  private val queryStore = DbQueryStore.getInstance()

  private val editor = JTextPane().apply {
    font = Font(Font.MONOSPACED, Font.PLAIN, UIUtil.getLabelFont().size + 1)
    border = JBUI.Borders.empty(6)
  }
  private val pageSizeBox = ComboBox(arrayOf(50, 100, 250, 500)).apply {
    selectedItem = 100
  }
  private val pageLabel = JBLabel(CobaltDbBundle.message("db.query.page", 1))
  private val statusLabel = JBLabel(CobaltDbBundle.message("db.toolwindow.status.idle"))

  private val tableModel = DefaultTableModel()
  private val resultTable = JBTable(tableModel).apply {
    autoResizeMode = JBTable.AUTO_RESIZE_OFF
  }
  private val textArea = JBTextArea().apply {
    isEditable = false
    lineWrap = true
    font = Font(Font.MONOSPACED, Font.PLAIN, UIUtil.getLabelFont().size)
  }

  private val runButton = JButton(CobaltDbBundle.message("db.toolwindow.run")).apply { addActionListener { runEditorQuery() } }
  private val previousButton = JButton("←").apply {
    toolTipText = CobaltDbBundle.message("db.query.prev")
    isEnabled = false
    addActionListener { lastRun?.let { execute(it.copy(page = it.page - 1)) } }
  }
  private val nextButton = JButton("→").apply {
    toolTipText = CobaltDbBundle.message("db.query.next")
    isEnabled = false
    addActionListener { lastRun?.let { execute(it.copy(page = it.page + 1)) } }
  }

  private data class QueryRun(val query: String, val pageSize: Int, val page: Int)

  private var connection: DbConnectionConfig? = null
  private var initialText = ""
  private var lastRun: QueryRun? = null
  private var isRunning = false
  private var lastResult: DbQueryResult? = null
  private var stylingQueued = false

  init {
    editor.styledDocument.addDocumentListener(object : DocumentListener {
      override fun insertUpdate(e: DocumentEvent?) = scheduleHighlight()
      override fun removeUpdate(e: DocumentEvent?) = scheduleHighlight()
      override fun changedUpdate(e: DocumentEvent?) = Unit
    })
    editor.addKeyListener(object : KeyAdapter() {
      override fun keyPressed(e: KeyEvent) {
        if (e.keyCode == KeyEvent.VK_ENTER && e.isControlDown) {
          e.consume()
          runEditorQuery()
        }
      }
    })

    val queryBar = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 4, 2)).apply {
      add(runButton)
      add(JButton(CobaltDbBundle.message("db.query.save")).apply { addActionListener { saveCurrentQuery() } })
      add(JButton(CobaltDbBundle.message("db.query.history")).apply { addActionListener { showHistoryPopup() } })
      add(JButton(CobaltDbBundle.message("db.query.saved")).apply { addActionListener { showSavedPopup() } })
    }

    val resultBar = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 4, 2)).apply {
      add(JBLabel(CobaltDbBundle.message("db.query.page.size")))
      add(pageSizeBox)
      add(previousButton)
      add(pageLabel)
      add(nextButton)
      add(JButton(CobaltDbBundle.message("db.query.copy.csv")).apply {
        addActionListener {
          lastResult?.let {
            ResultExporter.copyToClipboard(ResultExporter.toCsv(it))
            statusLabel.text = CobaltDbBundle.message("db.query.copied.csv")
          }
        }
      })
      add(JButton(CobaltDbBundle.message("db.query.copy.json")).apply {
        addActionListener {
          lastResult?.let {
            ResultExporter.copyToClipboard(ResultExporter.toJson(it))
            statusLabel.text = CobaltDbBundle.message("db.query.copied.json")
          }
        }
      })
      add(JButton(CobaltDbBundle.message("db.query.export")).apply {
        addActionListener { exportToFile() }
      })
      add(statusLabel)
    }

    val tabs = JBTabbedPane().apply {
      addTab(CobaltDbBundle.message("db.toolwindow.tab.grid"), JBScrollPane(resultTable))
      addTab(CobaltDbBundle.message("db.toolwindow.tab.text"), JBScrollPane(textArea))
    }

    val topPanel = JBPanel<JBPanel<*>>(BorderLayout(0, 2)).apply {
      add(queryBar, BorderLayout.NORTH)
      add(JBScrollPane(editor), BorderLayout.CENTER)
    }
    val bottomPanel = JBPanel<JBPanel<*>>(BorderLayout(0, 2)).apply {
      add(resultBar, BorderLayout.NORTH)
      add(tabs, BorderLayout.CENTER)
    }

    add(JBSplitter(true, 0.36f).apply {
      firstComponent = topPanel
      secondComponent = bottomPanel
    }, BorderLayout.CENTER)
  }

  /** `true` while the tab has no result and no text from the user. Only such a tab can get a different connection or query. */
  val isUnused: Boolean
    get() = lastRun == null && !isRunning && (editor.text.isBlank() || editor.text == initialText)

  fun open(connection: DbConnectionConfig, text: String, autoRun: Boolean = false) {
    check(isUnused) { "The tab is in use" }
    this.connection = connection
    editor.text = text
    initialText = editor.text
    scheduleHighlight()
    if (autoRun) runEditorQuery()
  }

  private fun scheduleHighlight() {
    if (stylingQueued) return
    stylingQueued = true
    SwingUtilities.invokeLater {
      stylingQueued = false
      QuerySyntaxStyler.apply(editor.styledDocument, connection?.kind)
    }
  }

  private fun runEditorQuery() {
    val query = editor.text.trim()
    if (query.isNotEmpty()) execute(QueryRun(query, pageSizeBox.selectedItem as? Int ?: 100, page = 0))
  }

  private fun execute(request: QueryRun) {
    if (isRunning) return
    val boundConnection = connection ?: run {
      statusLabel.text = CobaltDbBundle.message("db.toolwindow.no.connection")
      return
    }
    // The user can edit or delete the connection after the tab opens.
    val config = store.listConnections().firstOrNull { it.id == boundConnection.id } ?: run {
      statusLabel.text = CobaltDbBundle.message("db.toolwindow.connection.deleted")
      return
    }
    if (QueryRules.hasUnsupportedTransaction(config.kind, request.query)) {
      showError(CobaltDbBundle.message("db.query.transaction.unsupported"))
      return
    }

    val pagedQuery = QueryRules.paginate(config.kind, request.query, request.pageSize, request.page * request.pageSize)
    lastRun = request
    setRunning(true)
    pageLabel.text = CobaltDbBundle.message("db.query.page", request.page + 1)
    statusLabel.text = CobaltDbBundle.message("db.toolwindow.status.running")

    ApplicationManager.getApplication().executeOnPooledThread {
      queryStore.recordHistory(config.id, request.query)
      try {
        val password = store.getPassword(config.id)
        val result = clientFactory(config.kind).execute(config, password, pagedQuery.text)
        SwingUtilities.invokeLater {
          setRunning(false)
          applyResult(result)
          previousButton.isEnabled = pagedQuery.pageable && request.page > 0
          nextButton.isEnabled = pagedQuery.pageable && canHaveNextPage(config.kind, result, request.pageSize)
        }
      }
      catch (ex: Throwable) {
        SwingUtilities.invokeLater {
          setRunning(false)
          showError(if (isReplyTimeout(ex)) CobaltDbBundle.message("db.query.timeout") else ex.message ?: ex.javaClass.simpleName)
        }
      }
    }
  }

  private fun setRunning(running: Boolean) {
    isRunning = running
    runButton.isEnabled = !running
    previousButton.isEnabled = false
    nextButton.isEnabled = false
  }

  private fun showError(message: String) {
    statusLabel.text = CobaltDbBundle.message("db.toolwindow.status.error", message)
    textArea.text = message
  }

  private fun canHaveNextPage(kind: DbKind, result: DbQueryResult, pageSize: Int): Boolean = when (kind) {
    // These clients return the full reply as one row.
    DbKind.ELASTICSEARCH, DbKind.TYPESENSE -> true
    DbKind.SQLITE, DbKind.POSTGRES, DbKind.MYSQL, DbKind.MONGODB, DbKind.REDIS, DbKind.CLICKHOUSE, DbKind.SCYLLA ->
      result.rows.size >= pageSize
  }

  private fun isReplyTimeout(ex: Throwable): Boolean = when (ex) {
    is HttpConnectTimeoutException -> false
    is HttpTimeoutException -> true
    is SocketTimeoutException -> ex.message?.contains("connect", ignoreCase = true) != true
    else -> false
  }

  private fun applyResult(result: DbQueryResult) {
    lastResult = result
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

  private fun saveCurrentQuery() {
    val config = connection ?: return
    val text = editor.text.trim()
    if (text.isEmpty()) return
    val name = Messages.showInputDialog(
      project,
      CobaltDbBundle.message("db.query.save.prompt"),
      CobaltDbBundle.message("db.query.save"),
      Messages.getQuestionIcon(),
    )?.trim().orEmpty()
    if (name.isEmpty()) return
    ApplicationManager.getApplication().executeOnPooledThread {
      queryStore.saveQuery(config.id, name, text)
      SwingUtilities.invokeLater {
        statusLabel.text = CobaltDbBundle.message("db.query.saved.ok", name)
      }
    }
  }

  private fun showHistoryPopup() {
    val config = connection ?: return
    val history = queryStore.getHistory(config.id)
    if (history.isEmpty()) {
      statusLabel.text = CobaltDbBundle.message("db.query.history.empty")
      return
    }
    val clearItem = CobaltDbBundle.message("db.query.history.clear")
    JBPopupFactory.getInstance()
      .createPopupChooserBuilder(history + clearItem)
      .setTitle(CobaltDbBundle.message("db.query.history"))
      .setItemChosenCallback { chosen ->
        if (chosen == clearItem) queryStore.clearHistory(config.id) else openQuery(config, chosen)
      }
      .createPopup()
      .showInCenterOf(editor)
  }

  private fun showSavedPopup() {
    val config = connection ?: return
    val saved = queryStore.getSavedQueries(config.id)
    if (saved.isEmpty()) {
      statusLabel.text = CobaltDbBundle.message("db.query.saved.empty")
      return
    }
    val deletePrefix = CobaltDbBundle.message("db.query.saved.delete.prefix")
    val items = saved.map { it.name } + saved.map { "$deletePrefix${it.name}" }
    JBPopupFactory.getInstance()
      .createPopupChooserBuilder(items)
      .setTitle(CobaltDbBundle.message("db.query.saved"))
      .setItemChosenCallback { chosen ->
        if (chosen.startsWith(deletePrefix)) {
          val target = chosen.removePrefix(deletePrefix)
          ApplicationManager.getApplication().executeOnPooledThread {
            queryStore.deleteSavedQuery(config.id, target)
            SwingUtilities.invokeLater {
              statusLabel.text = CobaltDbBundle.message("db.query.saved.deleted", target)
            }
          }
        } else {
          saved.firstOrNull { it.name == chosen }?.let { openQuery(config, it.query) }
        }
      }
      .createPopup()
      .showInCenterOf(editor)
  }

  private fun exportToFile() {
    val result = lastResult ?: return
    val descriptor = FileSaverDescriptor(
      CobaltDbBundle.message("db.query.export"),
      CobaltDbBundle.message("db.query.export.description"),
      "json",
      "csv",
    )
    val wrapper = FileChooserFactory.getInstance().createSaveFileDialog(descriptor, project).save("results.json") ?: return
    val path = wrapper.file.toPath()
    val content = if (path.fileName.toString().endsWith(".csv", ignoreCase = true)) {
      ResultExporter.toCsv(result)
    } else {
      ResultExporter.toJson(result)
    }
    ApplicationManager.getApplication().executeOnPooledThread {
      try {
        Files.writeString(path, content, StandardCharsets.UTF_8)
        SwingUtilities.invokeLater {
          statusLabel.text = CobaltDbBundle.message("db.query.exported", path.fileName.toString())
        }
      } catch (ex: Exception) {
        SwingUtilities.invokeLater {
          statusLabel.text = CobaltDbBundle.message("db.toolwindow.status.error", ex.message ?: ex.javaClass.simpleName)
        }
      }
    }
  }
}
