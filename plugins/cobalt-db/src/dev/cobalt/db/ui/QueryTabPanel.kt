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
import dev.cobalt.db.store.DbConnectionStore
import dev.cobalt.db.store.DbQueryStore
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.awt.Font
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.JButton
import javax.swing.JTextPane
import javax.swing.SwingUtilities
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.table.DefaultTableModel

internal class QueryTabPanel(
  private val project: Project,
  private val connectionProvider: () -> DbConnectionConfig?,
  private val clientFactory: (DbKind) -> DbClient,
) : JBPanel<QueryTabPanel>(BorderLayout()) {
  private val store = DbConnectionStore.getInstance()
  private val queryStore = DbQueryStore.getInstance()
  private val queryRequestSeq = AtomicInteger(0)

  private val editor = JTextPane().apply {
    font = Font(Font.MONOSPACED, Font.PLAIN, UIUtil.getLabelFont().size + 1)
    border = JBUI.Borders.empty(6)
  }
  private val pageSizeBox = ComboBox(arrayOf(50, 100, 250, 500)).apply {
    selectedItem = 100
  }
  private val pageLabel = JBLabel("Page 1")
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

  private var currentPage = 0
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
          currentPage = 0
          runQuery()
        }
      }
    })

    val queryBar = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 4, 2)).apply {
      add(JButton(CobaltDbBundle.message("db.toolwindow.run")).apply {
        addActionListener {
          currentPage = 0
          runQuery()
        }
      })
      add(JButton(CobaltDbBundle.message("db.query.save")).apply { addActionListener { saveCurrentQuery() } })
      add(JButton(CobaltDbBundle.message("db.query.history")).apply { addActionListener { showHistoryPopup() } })
      add(JButton(CobaltDbBundle.message("db.query.saved")).apply { addActionListener { showSavedPopup() } })
    }

    val resultBar = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 4, 2)).apply {
      add(JBLabel(CobaltDbBundle.message("db.query.page.size")))
      add(pageSizeBox)
      add(JButton("←").apply {
        toolTipText = CobaltDbBundle.message("db.query.prev")
        addActionListener {
          if (currentPage > 0) {
            currentPage--
            runQuery()
          }
        }
      })
      add(pageLabel)
      add(JButton("→").apply {
        toolTipText = CobaltDbBundle.message("db.query.next")
        addActionListener {
          currentPage++
          runQuery()
        }
      })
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

  fun setQueryText(text: String, autoRun: Boolean = false) {
    editor.text = text
    currentPage = 0
    scheduleHighlight()
    if (autoRun) runQuery()
  }

  fun getQueryText(): String = editor.text

  fun refreshHighlight() = scheduleHighlight()

  private fun scheduleHighlight() {
    if (stylingQueued) return
    stylingQueued = true
    SwingUtilities.invokeLater {
      stylingQueued = false
      QuerySyntaxStyler.apply(editor.styledDocument, connectionProvider()?.kind)
    }
  }

  private fun runQuery() {
    val config = connectionProvider() ?: run {
      statusLabel.text = CobaltDbBundle.message("db.toolwindow.no.connection")
      return
    }
    val rawQuery = editor.text.trim()
    if (rawQuery.isEmpty()) return

    val pageSize = pageSizeBox.selectedItem as? Int ?: 100
    val offset = currentPage * pageSize
    val pagedQuery = applyPagination(config.kind, rawQuery, pageSize, offset)
    val reqId = queryRequestSeq.incrementAndGet()
    pageLabel.text = "Page ${currentPage + 1}"
    statusLabel.text = CobaltDbBundle.message("db.toolwindow.status.running")

    ApplicationManager.getApplication().executeOnPooledThread {
      queryStore.recordHistory(config.id, rawQuery)
      try {
        val password = store.getPassword(config.id)
        val result = clientFactory(config.kind).execute(config, password, pagedQuery)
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

  private fun applyPagination(kind: DbKind, query: String, limit: Int, offset: Int): String {
    return when (kind) {
      DbKind.SQLITE, DbKind.POSTGRES, DbKind.MYSQL, DbKind.CLICKHOUSE -> {
        val trimmed = query.trim().trimEnd(';')
        if (!trimmed.startsWith("SELECT", ignoreCase = true)) return query
        val limitClause = if (offset > 0) "LIMIT $limit OFFSET $offset" else "LIMIT $limit"
        val limitRegex = Regex("""\bLIMIT\s+\d+(\s+OFFSET\s+\d+)?\s*$""", RegexOption.IGNORE_CASE)
        if (limitRegex.containsMatchIn(trimmed)) trimmed.replace(limitRegex, limitClause)
        else "$trimmed $limitClause"
      }
      DbKind.MONGODB -> {
        if (!query.contains("\"find\"")) query
        else {
          var updated = if (Regex(""""skip"\s*:\s*\d+""").containsMatchIn(query)) {
            query.replace(Regex(""""skip"\s*:\s*\d+"""), "\"skip\": $offset")
          } else {
            val idx = query.lastIndexOf('}')
            if (idx > 0) query.substring(0, idx) + ", \"skip\": $offset }" else query
          }
          if (Regex(""""limit"\s*:\s*\d+""").containsMatchIn(updated)) {
            updated = updated.replace(Regex(""""limit"\s*:\s*\d+"""), "\"limit\": $limit")
          } else {
            val idx = updated.lastIndexOf('}')
            if (idx > 0) updated = updated.substring(0, idx) + ", \"limit\": $limit }"
          }
          updated
        }
      }
      DbKind.ELASTICSEARCH -> {
        if (!query.contains("_search")) query
        else if (Regex(""""from"\s*:\s*\d+""").containsMatchIn(query)) {
          query.replace(Regex(""""from"\s*:\s*\d+"""), "\"from\": $offset")
        } else {
          val idx = query.lastIndexOf('}')
          if (idx > 0) query.substring(0, idx) + ", \"from\": $offset, \"size\": $limit }" else query
        }
      }
      DbKind.TYPESENSE -> {
        if (!query.contains("/search")) query
        else {
          val page = (offset / limit) + 1
          val base = query.replace(Regex("""[?&]page=\d+"""), "")
          val sep = if ('?' in base) '&' else '?'
          "$base${sep}page=$page&per_page=$limit"
        }
      }
      else -> query
    }
  }

  private fun saveCurrentQuery() {
    val config = connectionProvider() ?: return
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
    val config = connectionProvider() ?: return
    val history = queryStore.getHistory(config.id)
    if (history.isEmpty()) {
      statusLabel.text = CobaltDbBundle.message("db.query.history.empty")
      return
    }
    JBPopupFactory.getInstance()
      .createPopupChooserBuilder(history)
      .setTitle(CobaltDbBundle.message("db.query.history"))
      .setItemChosenCallback { chosen -> setQueryText(chosen) }
      .createPopup()
      .showInCenterOf(editor)
  }

  private fun showSavedPopup() {
    val config = connectionProvider() ?: return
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
          saved.firstOrNull { it.name == chosen }?.let { setQueryText(it.query) }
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
    val wrapper = FileChooserFactory.getInstance().createSaveFileDialog(descriptor, project).save(null, "results.json") ?: return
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
