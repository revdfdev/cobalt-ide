package dev.cobalt.db.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.Messages
import com.intellij.ui.PopupHandler
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTabbedPane
import com.intellij.util.ui.JBUI
import dev.cobalt.db.CobaltDbBundle
import dev.cobalt.db.client.EditableTable
import dev.cobalt.db.client.SqlEditing
import dev.cobalt.db.client.clientFor
import dev.cobalt.db.client.submit
import dev.cobalt.db.model.DbConnectionConfig
import dev.cobalt.db.model.DbQueryResult
import dev.cobalt.db.query.QueryRules
import dev.cobalt.db.store.DbConnectionStore
import dev.cobalt.db.store.DbQueryStore
import java.awt.BorderLayout
import java.awt.FlowLayout

/**
 * Runs queries on one connection and shows the pages of the result as a grid or as text.
 * With an [item], the queries read the rows of that table, and the user can change them.
 */
internal class QueryResultPanel(
  private val project: Project,
  private val connection: DbConnectionConfig,
  parent: Disposable,
  private val recordHistory: Boolean,
  private val item: String? = null,
) : JBPanel<QueryResultPanel>(BorderLayout()) {
  private data class QueryRun(val query: String, val pageSize: Int, val page: Int)

  /** [table] is `null` if nobody can edit the rows, and [readOnlyReason] can say why. */
  private class LoadedResult(val result: DbQueryResult, val table: EditableTable?, val readOnlyReason: String = "")

  private val store = DbConnectionStore.getInstance()
  private val grid = ResultGrid(project)
  private val textField = createCodeField(project, "", "json", parent, isViewer = true)
  private val pageSizeBox = ComboBox(arrayOf(50, 100, 250, 500)).apply { selectedItem = 100 }
  private val pageLabel = JBLabel(CobaltDbBundle.message("db.query.page", 1))
  private val statusLabel = JBLabel(CobaltDbBundle.message("db.query.status.idle")).apply { putClientProperty("html.disable", true) }
  private val tabs = JBTabbedPane().apply {
    addTab(CobaltDbBundle.message("db.toolwindow.tab.grid"), JBScrollPane(grid))
    addTab(CobaltDbBundle.message("db.toolwindow.tab.text"), textField)
  }
  private var lastRun: QueryRun? = null
  private var lastResult: DbQueryResult? = null
  private var hasPrevious = false
  private var hasNext = false
  private var isErrorShown = false

  private var editedTable: EditableTable? = null

  var isRunning: Boolean = false
    private set(value) {
      field = value
      grid.isLocked = value
    }

  init {
    val canEdit = { editedTable != null && !isRunning }
    val hasEdits = { canEdit() && (grid.changeCount > 0 || grid.isEditing) }
    val deleteRow = DbAction("db.table.delete.row", AllIcons.General.Remove, { canEdit() && grid.selectedRow >= 0 }, run = grid::deleteSelectedRows)
    val editActions = if (item == null || clientFor(connection.kind) !is SqlEditing) emptyList() else listOf(
      Separator.create(),
      DbAction("db.table.add.row", AllIcons.General.Add, canEdit, run = grid::addRow),
      deleteRow,
      DbAction("db.table.revert", AllIcons.Actions.Rollback, hasEdits, run = grid::revert),
      DbAction("db.table.submit", AllIcons.Actions.Commit, hasEdits, run = ::submit),
      Separator.create(),
    )
    if (editActions.isNotEmpty()) {
      onKey("ctrl ENTER", ::submit)
      grid.onChange = ::showPendingChanges
      PopupHandler.installPopupMenu(grid, DefaultActionGroup(
        DbAction("db.table.edit.value", AllIcons.Actions.Edit, grid::canEditSelectedCell, run = grid::editSelectedCell),
        DbAction("db.table.set.null", null, grid::canEditSelectedCell, run = grid::setSelectedCellsToNull),
        Separator.create(),
        deleteRow,
      ), "CobaltDbGrid")
    }
    val toolbar = createToolbar("CobaltDbResult", this, listOf(
      DbAction("db.query.refresh", AllIcons.Actions.Refresh, { lastRun != null && !isRunning }) { lastRun?.let(::execute) },
      DbAction("db.query.prev", AllIcons.Actions.Back, { hasPrevious && !isRunning }) { lastRun?.let { execute(it.copy(page = it.page - 1)) } },
      DbAction("db.query.next", AllIcons.Actions.Forward, { hasNext && !isRunning }) { lastRun?.let { execute(it.copy(page = it.page + 1)) } },
    ) + editActions + listOf(
      DbAction("db.query.copy.csv", AllIcons.Actions.Copy, { lastResult != null }) {
        lastResult?.let { ResultExporter.copyToClipboard(ResultExporter.toCsv(it)) }
        showStatus(CobaltDbBundle.message("db.query.copied.csv"))
      },
      DbAction("db.query.copy.json", AllIcons.FileTypes.Json, { lastResult != null }) {
        lastResult?.let { ResultExporter.copyToClipboard(ResultExporter.toJson(it)) }
        showStatus(CobaltDbBundle.message("db.query.copied.json"))
      },
      DbAction("db.query.export", AllIcons.ToolbarDecorator.Export, { lastResult != null }) {
        lastResult?.let { ResultExporter.saveToFile(project, this, it, ::showStatus) }
      },
    ))
    add(JBPanel<JBPanel<*>>(BorderLayout()).apply {
      border = JBUI.Borders.empty(0, 6)
      add(toolbar.component, BorderLayout.WEST)
      add(statusLabel, BorderLayout.CENTER)
      add(JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.RIGHT, 6, 0)).apply {
        add(pageLabel)
        add(JBLabel(CobaltDbBundle.message("db.query.page.size")))
        add(pageSizeBox)
      }, BorderLayout.EAST)
    }, BorderLayout.NORTH)
    add(tabs, BorderLayout.CENTER)
    pageSizeBox.addActionListener {
      val run = lastRun
      if (run != null && run.pageSize != pageSizeBox.item) {
        execute(run.copy(pageSize = pageSizeBox.item, page = 0))
        // The user can keep the changes of the page, and then the query does not run.
        pageSizeBox.selectedItem = lastRun?.pageSize
      }
    }
  }

  fun run(query: String) = execute(QueryRun(query, pageSizeBox.item, page = 0))

  private fun execute(request: QueryRun) {
    if (isRunning || !confirmDiscard()) return
    if (QueryRules.hasUnsupportedTransaction(connection.kind, request.query)) {
      showError(CobaltDbBundle.message("db.query.transaction.unsupported"))
      return
    }
    val pagedQuery = QueryRules.paginate(connection.kind, request.query, request.pageSize, request.page * request.pageSize)
    lastRun = request
    isRunning = true
    hasPrevious = false
    hasNext = false
    pageLabel.text = CobaltDbBundle.message("db.query.page", request.page + 1)
    showStatus(CobaltDbBundle.message("db.toolwindow.status.running"))
    runInBackground(this, onError = {
      isRunning = false
      showError(it)
    }, compute = {
      // The user can edit or delete the connection after the tab opens.
      val config = store.refresh(connection) ?: error(CobaltDbBundle.message("db.toolwindow.connection.deleted"))
      if (recordHistory) DbQueryStore.getInstance().recordHistory(config.id, request.query)
      load(config, store.getPassword(config.id), pagedQuery.text)
    }) { loaded ->
      val result = loaded.result
      isRunning = false
      hasPrevious = pagedQuery.pageable && request.page > 0
      hasNext = pagedQuery.pageable && result.rows.size >= request.pageSize
      showResult(loaded)
    }
  }

  private fun load(config: DbConnectionConfig, password: String, query: String): LoadedResult {
    val client = clientFor(config.kind)
    val result = client.execute(config, password, query)
    if (item == null || client !is SqlEditing) return LoadedResult(result, null)
    val table = try {
      client.readTable(config, password, item).limitTo(result.columns)
    }
    catch (e: Exception) {
      // The user can still read the rows.
      return LoadedResult(result, null, CobaltDbBundle.message("db.table.readonly.error", e.message.orEmpty()))
    }
    return if (table.problemKey == null) LoadedResult(result, table) else LoadedResult(result, null, CobaltDbBundle.message(table.problemKey))
  }

  /** Returns `false` if the user wants to keep the changes that are not saved. */
  private fun confirmDiscard(): Boolean {
    if (!grid.finishEditing()) return false
    val count = grid.changeCount
    if (count == 0) return true
    val answer = Messages.showYesNoDialog(
      project,
      CobaltDbBundle.message("db.table.discard.question", count),
      CobaltDbBundle.message("db.table.discard.title"),
      CobaltDbBundle.message("db.table.discard"),
      CobaltDbBundle.message("db.cancel"),
      Messages.getWarningIcon(),
    )
    if (answer != Messages.YES) return false
    grid.revert()
    return true
  }

  private fun submit() {
    val table = editedTable ?: return
    val item = item ?: return
    if (isRunning || !grid.finishEditing()) return
    val changes = grid.changes
    if (changes.isEmpty()) return
    isRunning = true
    showStatus(CobaltDbBundle.message("db.table.saving"))
    runInBackground(this, onError = {
      // The changes stay in the grid, so the user can correct them.
      isRunning = false
      showPendingChanges()
      Messages.showErrorDialog(project, it, CobaltDbBundle.message("db.table.submit.failed"))
    }, compute = {
      val config = store.refresh(connection) ?: error(CobaltDbBundle.message("db.toolwindow.connection.deleted"))
      (clientFor(config.kind) as SqlEditing).submit(config, store.getPassword(config.id), item, table, changes)
    }) {
      isRunning = false
      grid.revert()
      lastRun?.let(::execute)
    }
  }

  private fun showPendingChanges() {
    val count = grid.changeCount
    showStatus(if (count == 0) "" else CobaltDbBundle.message("db.table.pending", count))
  }

  private fun showResult(loaded: LoadedResult) {
    val result = loaded.result
    lastResult = result
    editedTable = loaded.table
    grid.show(result, loaded.table)
    textField.text = result.rawText ?: ResultExporter.toJson(result)
    if (isErrorShown) tabs.selectedIndex = 0
    isErrorShown = false
    val status = CobaltDbBundle.message("db.toolwindow.status.result", result.rows.size, result.elapsedMs)
    showStatus(listOf(status, loaded.readOnlyReason).filter(String::isNotEmpty).joinToString(" · "))
  }

  private fun showError(message: String) {
    showStatus(CobaltDbBundle.message("db.toolwindow.status.error", message.lineSequence().first()))
    textField.text = message
    if (tabs.selectedIndex == 0) {
      isErrorShown = true
      tabs.selectedIndex = 1
    }
  }

  private fun showStatus(text: String) {
    statusLabel.text = text
    statusLabel.toolTipText = null
  }
}
