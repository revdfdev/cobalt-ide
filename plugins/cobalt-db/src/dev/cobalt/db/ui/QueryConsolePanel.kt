package dev.cobalt.db.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.ui.JBSplitter
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.util.ui.JBUI
import dev.cobalt.db.CobaltDbBundle
import dev.cobalt.db.model.DbConnectionConfig
import dev.cobalt.db.model.DbKind
import dev.cobalt.db.store.DbQueryStore
import java.awt.BorderLayout

/** A query editor with the result below it. */
internal class QueryConsolePanel(private val project: Project, tab: DbTab.Console, parent: Disposable) : JBPanel<QueryConsolePanel>(BorderLayout()) {
  private val connection = tab.connection
  private val queryStore = DbQueryStore.getInstance()
  private val editor = createCodeField(project, tab.text, editorExtension(connection.kind), parent)
  private val results = QueryResultPanel(project, connection, parent, recordHistory = true)

  init {
    val toolbar = createToolbar("CobaltDbConsole", editor, listOf(
      DbAction("db.toolwindow.run", AllIcons.Actions.Execute, { !results.isRunning }, run = ::runQuery),
      DbAction("db.query.save", AllIcons.Actions.MenuSaveall, run = ::saveQuery),
      DbAction("db.query.saved", AllIcons.Nodes.Bookmark, run = ::showSaved),
      DbAction("db.query.history", AllIcons.Vcs.History, run = ::showHistory),
    ))
    editor.onKey("ctrl ENTER", ::runQuery)
    val header = borderPanel().apply {
      add(toolbar.component, BorderLayout.WEST)
      add(locationLabel(connection), BorderLayout.EAST)
    }
    val splitter = JBSplitter(true, 0.4f).apply {
      firstComponent = borderPanel(north = header, center = editor)
      secondComponent = results
    }
    add(withShell(project, connection, parent, splitter), BorderLayout.CENTER)
    if (tab.runNow) runQuery()
  }

  /** Runs the selected text, or all text without a selection. */
  private fun runQuery() {
    val query = (editor.editor?.selectionModel?.selectedText ?: editor.text).trim()
    if (query.isNotEmpty()) results.run(query)
  }

  private fun saveQuery() {
    val text = editor.text.trim()
    if (text.isEmpty()) return
    val name = Messages.showInputDialog(
      project,
      CobaltDbBundle.message("db.query.save.prompt"),
      CobaltDbBundle.message("db.query.save"),
      Messages.getQuestionIcon(),
    )?.trim().orEmpty()
    if (name.isNotEmpty()) queryStore.saveQuery(connection.id, name, text)
  }

  private fun showHistory() {
    val clearItem = CobaltDbBundle.message("db.query.history.clear")
    val history = queryStore.getHistory(connection.id)
    if (history.isEmpty()) return showNothing("db.query.history.empty")
    showChooser("db.query.history", history + clearItem) { chosen ->
      if (chosen == clearItem) queryStore.clearHistory(connection.id) else openConsole(project, connection, chosen)
    }
  }

  private fun showSaved() {
    val saved = queryStore.getSavedQueries(connection.id)
    if (saved.isEmpty()) return showNothing("db.query.saved.empty")
    val deletePrefix = CobaltDbBundle.message("db.query.saved.delete.prefix")
    val items = saved.map { it.name } + saved.map { "$deletePrefix ${it.name}" }
    showChooser("db.query.saved", items) { chosen ->
      val query = saved.firstOrNull { it.name == chosen }
      if (query != null) openConsole(project, connection, query.query)
      else queryStore.deleteSavedQuery(connection.id, chosen.removePrefix("$deletePrefix "))
    }
  }

  private fun showChooser(titleKey: String, items: List<String>, onChosen: (String) -> Unit) {
    JBPopupFactory.getInstance()
      .createPopupChooserBuilder(items)
      .setTitle(CobaltDbBundle.message(titleKey))
      .setItemChosenCallback(onChosen)
      .createPopup()
      .showInCenterOf(editor)
  }

  private fun showNothing(messageKey: String) {
    JBPopupFactory.getInstance().createMessage(CobaltDbBundle.message(messageKey)).showInCenterOf(editor)
  }
}

internal fun locationLabel(connection: DbConnectionConfig): JBLabel =
  JBLabel(listOf(connection.name, connection.database).filter(String::isNotBlank).joinToString(" › "), AllIcons.Nodes.DataSchema, JBLabel.LEADING).apply {
    putClientProperty("html.disable", true)
    border = JBUI.Borders.empty(0, 8)
  }

private fun editorExtension(kind: DbKind): String = when (kind) {
  DbKind.MONGODB, DbKind.TYPESENSE, DbKind.ELASTICSEARCH -> "json"
  DbKind.REDIS -> "sh"
  DbKind.SQLITE, DbKind.POSTGRES, DbKind.MYSQL, DbKind.CLICKHOUSE, DbKind.SCYLLA -> "sql"
}
