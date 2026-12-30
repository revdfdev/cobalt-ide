package dev.cobalt.db.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.ui.JBSplitter
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTabbedPane
import com.intellij.util.ui.JBUI
import dev.cobalt.db.CobaltDbBundle
import dev.cobalt.db.client.DocumentQuery
import dev.cobalt.db.client.ExtendedJson
import dev.cobalt.db.client.MongoCollection
import dev.cobalt.db.model.DbQueryResult
import dev.cobalt.db.model.MAX_RESULT_ROWS
import dev.cobalt.db.store.DbConnectionStore
import java.awt.BorderLayout
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import javax.swing.JButton

private const val PAGE_SIZE = 20
private const val NEW_DOCUMENT = "{\n  \n}"

/** The page of one collection, with the same tabs as in MongoDB Compass. */
internal class MongoCollectionPanel(private val project: Project, private val tab: DbTab.Collection, private val tabDisposable: Disposable) :
  JBPanel<MongoCollectionPanel>(BorderLayout()) {

  init {
    val tabs = JBTabbedPane().apply {
      addTab(CobaltDbBundle.message("db.mongo.tab.documents"), DocumentsTab())
      addTab(CobaltDbBundle.message("db.mongo.tab.aggregations"), AggregationsTab())
      addTab(CobaltDbBundle.message("db.mongo.tab.schema"), SummaryTab(::loadSchema))
      addTab(CobaltDbBundle.message("db.mongo.tab.indexes"), SummaryTab(::loadIndexes))
      addChangeListener { (selectedComponent as? SummaryTab)?.loadOnce() }
    }
    val title = locationLabel(tab.connection).apply { text = "$text › ${tab.name}" }
    add(withShell(project, tab.connection, tabDisposable, borderPanel(north = title.apply { border = JBUI.Borders.empty(8) }, center = tabs)), BorderLayout.CENTER)
  }

  /** Call on a background thread, because it reads the password store. */
  private fun collection(): MongoCollection {
    val store = DbConnectionStore.getInstance()
    val config = store.refresh(tab.connection) ?: error(CobaltDbBundle.message("db.toolwindow.connection.deleted"))
    return MongoCollection(config, store.getPassword(config.id), tab.name)
  }

  private fun loadSchema(): DbQueryResult {
    val columns = listOf("db.mongo.schema.field", "db.mongo.schema.types", "db.mongo.schema.present", "db.mongo.schema.examples")
    val fields = collection().schema()
    val rows = fields.map { field ->
      val types = field.types.entries.joinToString(", ") { (type, count) -> if (count == field.present) type else "$type ${count * 100 / field.present}%" }
      listOf(field.path, types, "${field.present * 100 / field.sampleSize}%", field.examples.joinToString(", "))
    }
    val hint = CobaltDbBundle.message("db.mongo.schema.hint", fields.firstOrNull()?.sampleSize ?: 0)
    return DbQueryResult(columns.map { CobaltDbBundle.message(it) }, rows, message = hint)
  }

  private fun loadIndexes(): DbQueryResult {
    val columns = listOf("db.mongo.index.name", "db.mongo.index.keys", "db.mongo.index.properties").map { CobaltDbBundle.message(it) }
    return DbQueryResult(columns, collection().indexes().map { listOf(it.name, it.keys, it.properties) })
  }

  private inner class DocumentsTab : JBPanel<DocumentsTab>(BorderLayout()) {
    private val filterField = createCodeField(project, "", "json", isOneLine = true)
    private val projectField = createCodeField(project, "", "json", isOneLine = true)
    private val sortField = createCodeField(project, "", "json", isOneLine = true)
    private val statusLabel = JBLabel().apply { putClientProperty("html.disable", true) }
    private val view = DocumentsView(project, tabDisposable, DocumentActions(::edit, ::clone, ::delete))
    private var query = DocumentQuery(emptyMap(), emptyMap(), emptyMap(), page = 0, pageSize = PAGE_SIZE)
    private var documentCount = 0
    private var total: Long? = null
    private var requestNumber = 0

    init {
      filterField.setPlaceholder(CobaltDbBundle.message("db.mongo.filter.example"))
      projectField.setPlaceholder("{ name: 1 }")
      sortField.setPlaceholder("{ createdAt: -1 }")
      listOf(filterField, projectField, sortField).forEach { it.onKey("ENTER", ::find) }

      val queryBar = JBPanel<JBPanel<*>>(GridBagLayout()).apply {
        border = JBUI.Borders.empty(6)
        fun cell(column: Int, row: Int, weight: Double, width: Int = 1) = GridBagConstraints().apply {
          gridx = column
          gridy = row
          weightx = weight
          gridwidth = width
          fill = GridBagConstraints.HORIZONTAL
          insets = JBUI.insets(2, 4)
        }
        add(JBLabel(CobaltDbBundle.message("db.mongo.filter")), cell(0, 0, 0.0))
        add(filterField, cell(1, 0, 1.0, width = 3))
        add(JButton(CobaltDbBundle.message("db.mongo.reset")).apply { addActionListener { reset() } }, cell(4, 0, 0.0))
        add(JButton(CobaltDbBundle.message("db.mongo.find")).apply { addActionListener { find() } }, cell(5, 0, 0.0))
        add(JBLabel(CobaltDbBundle.message("db.mongo.project")), cell(0, 1, 0.0))
        add(projectField, cell(1, 1, 1.0))
        add(JBLabel(CobaltDbBundle.message("db.mongo.sort")), cell(2, 1, 0.0))
        add(sortField, cell(3, 1, 1.0))
      }
      val toolbar = createToolbar("CobaltDbDocuments", this, listOf(
        DbAction("db.mongo.insert", AllIcons.General.Add) { edit(documentDialog(project, "db.mongo.insert.title", NEW_DOCUMENT, ::insert)) },
        DbAction("db.query.refresh", AllIcons.Actions.Refresh) { load() },
        DbAction("db.query.prev", AllIcons.Actions.Back, { query.page > 0 }) { load(query.copy(page = query.page - 1)) },
        DbAction("db.query.next", AllIcons.Actions.Forward, ::hasNext) { load(query.copy(page = query.page + 1)) },
        DbAction("db.query.export.page", AllIcons.ToolbarDecorator.Export, { documentCount > 0 }) {
          ResultExporter.saveToFile(project, this, view.toResult()) { statusLabel.text = it }
        },
      ) + view.modeActions)
      val toolbarRow = borderPanel().apply {
        border = JBUI.Borders.empty(0, 6)
        add(toolbar.component, BorderLayout.WEST)
        add(statusLabel, BorderLayout.CENTER)
      }
      add(borderPanel(north = queryBar, south = toolbarRow), BorderLayout.NORTH)
      add(view, BorderLayout.CENTER)
      load()
    }

    private fun hasNext(): Boolean = total?.let { (query.page + 1L) * PAGE_SIZE < it } ?: (documentCount == PAGE_SIZE)

    private fun reset() {
      listOf(filterField, projectField, sortField).forEach { it.text = "" }
      find()
    }

    private fun find() {
      try {
        load(DocumentQuery(
          ExtendedJson.parseDocument(filterField.text),
          ExtendedJson.parseDocument(projectField.text),
          ExtendedJson.parseDocument(sortField.text),
          page = 0,
          pageSize = PAGE_SIZE,
        ))
      }
      catch (e: IllegalArgumentException) {
        showError(e.message.orEmpty())
      }
      catch (e: IllegalStateException) {
        showError(e.message.orEmpty())
      }
    }

    private fun load(newQuery: DocumentQuery = query) {
      query = newQuery
      // A slow answer to an older query must not replace a newer one.
      val number = ++requestNumber
      statusLabel.text = CobaltDbBundle.message("db.toolwindow.status.running")
      runInBackground(this, { if (number == requestNumber) showError(it) }, { collection().find(newQuery) }) { page ->
        if (number != requestNumber) return@runInBackground
        documentCount = page.documents.size
        total = page.total
        view.show(page.documents)
        val first = newQuery.page * PAGE_SIZE + 1
        statusLabel.text = when {
          page.documents.isEmpty() -> CobaltDbBundle.message("db.mongo.status.empty")
          page.total == null -> CobaltDbBundle.message("db.mongo.status.uncounted", first, first + documentCount - 1)
          else -> CobaltDbBundle.message("db.mongo.status.page", first, first + documentCount - 1, page.total)
        }
      }
    }

    private fun showError(message: String) {
      statusLabel.text = CobaltDbBundle.message("db.toolwindow.status.error", message)
    }

    private fun edit(dialog: TextDialog) {
      if (dialog.showAndGet()) load()
    }

    private fun insert(value: Any?) {
      @Suppress("UNCHECKED_CAST")
      val documents = (value as? List<*> ?: listOf(value)) as List<Map<String, Any?>>
      collection().insert(documents)
    }

    private fun edit(document: Map<String, Any?>) {
      edit(documentDialog(project, "db.mongo.edit.title", ExtendedJson.pretty(document)) { edited ->
        @Suppress("UNCHECKED_CAST")
        check(collection().update(document, edited as? Map<String, Any?> ?: error(CobaltDbBundle.message("db.mongo.one.document")))) {
          CobaltDbBundle.message("db.mongo.changed")
        }
      })
    }

    private fun clone(document: Map<String, Any?>) =
      edit(documentDialog(project, "db.mongo.clone.title", ExtendedJson.pretty(document - "_id"), ::insert))

    private fun delete(document: Map<String, Any?>) {
      val id = ExtendedJson.compact(document["_id"])
      val answer = Messages.showYesNoDialog(
        project,
        CobaltDbBundle.message("db.mongo.delete.question", id, tab.name, tab.connection.name),
        CobaltDbBundle.message("db.mongo.delete"),
        CobaltDbBundle.message("db.toolwindow.delete"),
        CobaltDbBundle.message("db.cancel"),
        Messages.getWarningIcon(),
      )
      if (answer == Messages.YES) runInBackground(this, ::showError, { collection().delete(document["_id"]) }) { load() }
    }
  }

  private inner class AggregationsTab : JBPanel<AggregationsTab>(BorderLayout()) {
    private val pipelineField = createCodeField(project, "[\n  { \"\$match\": {} },\n  { \"\$limit\": 20 }\n]", "json", tabDisposable)
    private val statusLabel = JBLabel().apply { putClientProperty("html.disable", true) }
    private val view = DocumentsView(project, tabDisposable, actions = null)
    private var isRunning = false

    init {
      val toolbar = createToolbar("CobaltDbAggregation", this, listOf(DbAction("db.toolwindow.run", AllIcons.Actions.Execute, { !isRunning }, run = ::run)) + view.modeActions)
      pipelineField.onKey("ctrl ENTER", ::run)
      val header = borderPanel().apply {
        border = JBUI.Borders.empty(0, 6)
        add(toolbar.component, BorderLayout.WEST)
        add(statusLabel, BorderLayout.CENTER)
      }
      add(header, BorderLayout.NORTH)
      add(JBSplitter(true, 0.4f).apply {
        firstComponent = pipelineField
        secondComponent = view
      }, BorderLayout.CENTER)
    }

    private fun run() {
      if (isRunning) return
      val pipeline = try {
        ExtendedJson.parse(pipelineField.text) as? List<*> ?: error(CobaltDbBundle.message("db.mongo.pipeline.array"))
      }
      catch (e: IllegalArgumentException) {
        showError(e.message.orEmpty())
        return
      }
      catch (e: IllegalStateException) {
        showError(e.message.orEmpty())
        return
      }
      val writes = pipeline.any { stage -> (stage as? Map<*, *>)?.keys.orEmpty().any { it == "\$out" || it == "\$merge" } }
      if (writes && !confirmWrite()) return
      isRunning = true
      statusLabel.text = CobaltDbBundle.message("db.toolwindow.status.running")
      runInBackground(this, ::showError, { collection().aggregate(pipeline, MAX_RESULT_ROWS) }) { documents ->
        isRunning = false
        view.show(documents)
        statusLabel.text = CobaltDbBundle.message("db.mongo.status.aggregation", documents.size)
      }
    }

    private fun confirmWrite(): Boolean = Messages.showYesNoDialog(
      project,
      CobaltDbBundle.message("db.mongo.pipeline.writes", tab.connection.name),
      CobaltDbBundle.message("db.mongo.tab.aggregations"),
      Messages.getWarningIcon(),
    ) == Messages.YES

    private fun showError(message: String) {
      isRunning = false
      statusLabel.text = CobaltDbBundle.message("db.toolwindow.status.error", message)
    }
  }

  /** A table that loads when the user opens the tab for the first time. */
  private inner class SummaryTab(private val compute: () -> DbQueryResult) : JBPanel<SummaryTab>(BorderLayout()) {
    private val grid = ResultGrid(project)
    private val statusLabel = JBLabel().apply { putClientProperty("html.disable", true) }
    private var isLoaded = false

    init {
      val toolbar = createToolbar("CobaltDbSummary", this, listOf(DbAction("db.query.refresh", AllIcons.Actions.Refresh, run = ::load)))
      add(borderPanel().apply {
        border = JBUI.Borders.empty(0, 6)
        add(toolbar.component, BorderLayout.WEST)
        add(statusLabel, BorderLayout.CENTER)
      }, BorderLayout.NORTH)
      add(JBScrollPane(grid), BorderLayout.CENTER)
    }

    fun loadOnce() {
      if (!isLoaded) load()
    }

    private fun load() {
      isLoaded = true
      statusLabel.text = CobaltDbBundle.message("db.toolwindow.status.running")
      runInBackground(this, { statusLabel.text = CobaltDbBundle.message("db.toolwindow.status.error", it) }, compute) {
        grid.show(it)
        statusLabel.text = it.message
      }
    }
  }
}
