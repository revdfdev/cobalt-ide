package dev.cobalt.db.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.Separator
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.ui.ColoredTreeCellRenderer
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.DoubleClickListener
import com.intellij.ui.PopupHandler
import com.intellij.ui.SearchTextField
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.treeStructure.Tree
import com.intellij.util.ui.JBUI
import dev.cobalt.db.CobaltDbBundle
import dev.cobalt.db.client.Ddl
import dev.cobalt.db.client.ExtendedJson
import dev.cobalt.db.client.clientFor
import dev.cobalt.db.model.DbConnectionConfig
import dev.cobalt.db.model.DbItem
import dev.cobalt.db.model.DbKind
import dev.cobalt.db.store.DbConnectionStore
import dev.cobalt.db.store.DbQueryStore
import java.awt.BorderLayout
import java.awt.event.MouseEvent
import javax.swing.Icon
import javax.swing.JTree
import javax.swing.SwingUtilities
import javax.swing.event.DocumentEvent
import javax.swing.event.TreeExpansionEvent
import javax.swing.event.TreeWillExpandListener
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel
import javax.swing.tree.TreePath
import javax.swing.tree.TreeSelectionModel

/** One entry of the explorer. [connection] has the database of the entry. */
private class DbEntry(
  val connection: DbConnectionConfig,
  val text: String,
  val type: Type,
  val detail: String = "",
  val isView: Boolean = false,
) {
  enum class Type { CONNECTION, DATABASE, ITEM, COLUMN, MESSAGE, ERROR }

  /** `null` until the first load. */
  var children: List<DbEntry>? = null
  var isLoading: Boolean = false
  var isExpanded: Boolean = false

  val canHaveChildren: Boolean
    get() = when (type) {
      Type.CONNECTION, Type.DATABASE -> true
      Type.ITEM -> hasColumns(connection.kind)
      Type.COLUMN, Type.MESSAGE, Type.ERROR -> false
    }
}

private fun hasColumns(kind: DbKind): Boolean = when (kind) {
  DbKind.SQLITE, DbKind.POSTGRES, DbKind.MYSQL, DbKind.CLICKHOUSE, DbKind.SCYLLA -> true
  DbKind.MONGODB, DbKind.REDIS, DbKind.TYPESENSE, DbKind.ELASTICSEARCH -> false
}

/** The tree of the connections, databases, tables or collections, and columns. A branch loads when the user opens it. */
internal class DbExplorerPanel(private val project: Project) : JBPanel<DbExplorerPanel>(BorderLayout()) {
  private val store = DbConnectionStore.getInstance()
  private val root = DefaultMutableTreeNode()
  private val treeModel = DefaultTreeModel(root)
  private val tree = Tree(treeModel)
  private val filterField = SearchTextField(false)
  private var connections = emptyList<DbEntry>()
  private var isRebuilding = false

  private val addAction = DbAction("db.toolwindow.add", AllIcons.General.Add, run = ::addConnection)
  private val refreshAction = DbAction("db.toolwindow.refresh", AllIcons.Actions.Refresh, { selected() != null }, run = ::refresh)
  private val consoleAction = DbAction("db.explorer.console", AllIcons.Actions.RunAnything, { selected() != null }, run = ::newConsole)
  private val shellAction = DbAction("db.explorer.shell", AllIcons.Debugger.Console, { selected()?.let { hasShell(it.connection.kind) } == true }) {
    selected()?.let { openShell(project, it.connection) }
  }
  private val openAction = DbAction("db.explorer.open", AllIcons.Nodes.DataTables, { selected()?.type == DbEntry.Type.ITEM }, run = ::openSelected)
  private val newDatabaseAction = DbAction(
    "db.explorer.new.database",
    AllIcons.Actions.NewFolder,
    isVisible = { selected().let { it?.type == DbEntry.Type.CONNECTION && Ddl.hasDatabases(it.connection.kind) } },
    run = ::createDatabase,
  )
  private val newTableAction = DbAction("db.explorer.new.table", AllIcons.Actions.AddFile, isVisible = { canCreateItem(isMongo = false) }, run = ::createTable)
  private val newCollectionAction =
    DbAction("db.explorer.new.collection", AllIcons.Actions.AddFile, isVisible = { canCreateItem(isMongo = true) }, run = ::createCollection)
  private val dropAction = DbAction("db.explorer.drop", AllIcons.Actions.GC, isVisible = ::canDrop, run = ::dropSelected)
  private val editAction = DbAction("db.toolwindow.edit", AllIcons.Actions.Edit, { selected() != null }, run = ::editConnection)
  private val deleteAction = DbAction("db.toolwindow.delete", AllIcons.General.Remove, { selected()?.type == DbEntry.Type.CONNECTION }, run = ::deleteConnection)

  val titleActions: List<AnAction> = listOf(addAction, refreshAction, consoleAction, shellAction)

  init {
    tree.isRootVisible = false
    tree.showsRootHandles = true
    tree.selectionModel.selectionMode = TreeSelectionModel.SINGLE_TREE_SELECTION
    tree.cellRenderer = EntryRenderer()
    tree.accessibleContext.accessibleName = CobaltDbBundle.message("db.toolwindow.connections")
    tree.emptyText.text = CobaltDbBundle.message("db.explorer.empty")
    tree.emptyText.appendLine(CobaltDbBundle.message("db.toolwindow.add"), SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES) { addConnection() }
    tree.addTreeWillExpandListener(object : TreeWillExpandListener {
      override fun treeWillExpand(event: TreeExpansionEvent) = onExpansion(event, isExpanded = true)
      override fun treeWillCollapse(event: TreeExpansionEvent) = onExpansion(event, isExpanded = false)
    })
    object : DoubleClickListener() {
      override fun onDoubleClick(event: MouseEvent): Boolean {
        if (selected()?.type != DbEntry.Type.ITEM || tree.getPathForLocation(event.x, event.y) == null) return false
        openSelected()
        return true
      }
    }.installOn(tree)
    // With columns below a table, the double-click must open the table and not the branch.
    tree.toggleClickCount = 0
    tree.onKey("ENTER", ::openSelected)
    PopupHandler.installPopupMenu(
      tree,
      DefaultActionGroup(openAction, consoleAction, shellAction, Separator.create(), newDatabaseAction, newTableAction, newCollectionAction, dropAction, Separator.create(), refreshAction, Separator.create(), editAction, deleteAction),
      "CobaltDbExplorer",
    )

    filterField.textEditor.emptyText.text = CobaltDbBundle.message("db.explorer.filter")
    filterField.addDocumentListener(object : DocumentAdapter() {
      override fun textChanged(e: DocumentEvent) = rebuild()
    })
    add(filterField.apply { border = JBUI.Borders.empty(4, 6) }, BorderLayout.NORTH)
    add(JBScrollPane(tree).apply { border = JBUI.Borders.empty() }, BorderLayout.CENTER)
    reloadConnections()
  }

  private fun entryOf(path: TreePath?): DbEntry? = (path?.lastPathComponent as? DefaultMutableTreeNode)?.userObject as? DbEntry

  private fun selected(): DbEntry? = entryOf(tree.selectionPath)

  private fun onExpansion(event: TreeExpansionEvent, isExpanded: Boolean) {
    if (isRebuilding) return
    val entry = entryOf(event.path) ?: return
    entry.isExpanded = isExpanded
    if (isExpanded && entry.children == null) load(entry)
  }

  private fun load(entry: DbEntry) {
    if (entry.isLoading) return
    entry.isLoading = true
    fun finish(children: List<DbEntry>) {
      entry.isLoading = false
      entry.children = children
      // The listener of the tree cannot change the tree, so the change comes after it.
      rebuild()
    }
    runInBackground(this, onError = { finish(listOf(DbEntry(entry.connection, it, DbEntry.Type.ERROR))) }, compute = { loadChildren(entry) }, onDone = ::finish)
  }

  private fun loadChildren(entry: DbEntry): List<DbEntry> {
    val config = store.refresh(entry.connection) ?: error(CobaltDbBundle.message("db.toolwindow.connection.deleted"))
    val password = store.getPassword(config.id)
    val client = clientFor(config.kind)
    val children = when (entry.type) {
      DbEntry.Type.CONNECTION -> {
        val databases = client.listDatabases(config, password)
        databases?.map { DbEntry(config.copy(database = it), it, DbEntry.Type.DATABASE) }
          ?: client.listItems(config, password).map { DbEntry(config, it.name, DbEntry.Type.ITEM, isView = it.isView) }
      }
      DbEntry.Type.DATABASE -> client.listItems(config, password).map { DbEntry(config, it.name, DbEntry.Type.ITEM, isView = it.isView) }
      DbEntry.Type.ITEM -> client.listColumns(config, password, entry.text).map { DbEntry(config, it.name, DbEntry.Type.COLUMN, it.type) }
      DbEntry.Type.COLUMN, DbEntry.Type.MESSAGE, DbEntry.Type.ERROR -> emptyList()
    }
    return children.ifEmpty { listOf(DbEntry(config, CobaltDbBundle.message("db.explorer.nothing"), DbEntry.Type.MESSAGE)) }
  }

  /** Creates the nodes again from the loaded entries. The filter applies to databases and items that are already loaded. */
  private fun rebuild() {
    val filter = filterField.text.trim()
    val selection = selected()
    val expanded = ArrayList<DefaultMutableTreeNode>()
    var selectedNode: DefaultMutableTreeNode? = null

    fun matches(entry: DbEntry): Boolean = entry.text.contains(filter, ignoreCase = true)

    fun addNodes(parent: DefaultMutableTreeNode, entries: List<DbEntry>, showAll: Boolean) {
      for (entry in entries) {
        val hasMatchBelow = entry.type == DbEntry.Type.DATABASE && entry.children.orEmpty().any(::matches)
        val isConnection = entry.type == DbEntry.Type.CONNECTION
        if (!showAll && !isConnection && !matches(entry) && !hasMatchBelow) continue
        val node = DefaultMutableTreeNode(entry)
        parent.add(node)
        if (entry === selection) selectedNode = node
        val children = entry.children
        if (children != null) addNodes(node, children, showAll || (!isConnection && matches(entry) && !hasMatchBelow))
        else if (entry.canHaveChildren) node.add(DefaultMutableTreeNode(DbEntry(entry.connection, CobaltDbBundle.message("db.explorer.loading"), DbEntry.Type.MESSAGE)))
        if (entry.isExpanded || (filter.isNotEmpty() && hasMatchBelow)) expanded.add(node)
      }
    }

    isRebuilding = true
    try {
      root.removeAllChildren()
      addNodes(root, connections, showAll = filter.isEmpty())
      treeModel.reload()
      expanded.forEach { tree.expandPath(TreePath(it.path)) }
      selectedNode?.let { tree.selectionPath = TreePath(it.path) }
    }
    finally {
      isRebuilding = false
    }
  }

  private fun reloadConnections(selectId: String? = null) {
    val previous = connections.associateBy { it.connection }
    // An unchanged connection keeps its loaded branches.
    connections = store.listConnections().map { previous[it] ?: DbEntry(it, it.name, DbEntry.Type.CONNECTION, it.kind.displayName) }
    rebuild()
    val node = root.children().asSequence().firstOrNull { ((it as DefaultMutableTreeNode).userObject as DbEntry).connection.id == selectId } ?: return
    val path = TreePath((node as DefaultMutableTreeNode).path)
    tree.selectionPath = path
    // The expansion starts the load, and that needs the listeners outside a rebuild.
    SwingUtilities.invokeLater { tree.expandPath(path) }
  }

  private fun refresh() {
    val entry = selected() ?: return
    reload(if (entry.canHaveChildren) entry else selectedParent() ?: return)
  }

  private fun selectedParent(): DbEntry? = entryOf(tree.selectionPath?.parentPath)

  private fun reload(target: DbEntry) {
    target.children = null
    target.isExpanded = true
    rebuild()
    load(target)
  }

  /** The entry that has the tables: the database, or the connection to a SQLite file. */
  private fun selectedDatabase(): DbEntry? {
    val entry = selected() ?: return null
    return when (entry.type) {
      DbEntry.Type.DATABASE -> entry
      DbEntry.Type.ITEM -> selectedParent()
      DbEntry.Type.CONNECTION -> entry.takeIf { it.connection.kind == DbKind.SQLITE }
      DbEntry.Type.COLUMN, DbEntry.Type.MESSAGE, DbEntry.Type.ERROR -> null
    }
  }

  private fun canCreateItem(isMongo: Boolean): Boolean {
    val kind = selectedDatabase()?.connection?.kind ?: return false
    return Ddl.hasTables(kind) && (kind == DbKind.MONGODB) == isMongo
  }

  private fun canDrop(): Boolean {
    val entry = selected() ?: return false
    return when (entry.type) {
      DbEntry.Type.DATABASE -> Ddl.hasDatabases(entry.connection.kind)
      DbEntry.Type.ITEM -> Ddl.hasTables(entry.connection.kind)
      else -> false
    }
  }

  private fun createDatabase() {
    val entry = selected() ?: return
    if (entry.connection.kind == DbKind.MONGODB) {
      // MongoDB creates a database together with its first collection.
      val database = askName("db.explorer.new.database", "db.explorer.database.name") ?: return
      val collection = askName("db.explorer.new.database", "db.explorer.first.collection") ?: return
      createCollection(entry, entry.connection.copy(database = database), collection)
      return
    }
    // The server can no longer have the database of the connection. Only PostgreSQL needs one here.
    val config = if (entry.connection.kind == DbKind.POSTGRES) entry.connection else entry.connection.copy(database = "")
    runStatement(entry, config, "db.explorer.new.database", Ddl.databaseTemplate(config.kind))
  }

  private fun createTable() {
    val entry = selectedDatabase() ?: return
    runStatement(entry, entry.connection, "db.explorer.new.table", Ddl.tableTemplate(entry.connection))
  }

  private fun createCollection() {
    val entry = selectedDatabase() ?: return
    createCollection(entry, entry.connection, askName("db.explorer.new.collection", "db.explorer.collection.name") ?: return)
  }

  private fun createCollection(entry: DbEntry, config: DbConnectionConfig, name: String) =
    execute(entry, config, ExtendedJson.compact(mapOf("create" to name)))

  private fun askName(titleKey: String, promptKey: String): String? =
    Messages.showInputDialog(project, CobaltDbBundle.message(promptKey), menuTitle(titleKey), null)?.trim()?.takeIf(String::isNotEmpty)

  private fun menuTitle(key: String): String = CobaltDbBundle.message(key).removeSuffix("…")

  /** The user completes the statement. The dialog stays open if the server refuses it. */
  private fun runStatement(entry: DbEntry, config: DbConnectionConfig, titleKey: String, template: String) {
    val title = CobaltDbBundle.message("db.explorer.statement.title", menuTitle(titleKey), config.name)
    if (TextDialog(project, title, template, "sql", "db.explorer.create") { runNow(config, it) }.showAndGet()) reload(entry)
  }

  private fun dropSelected() {
    val entry = selected() ?: return
    val parent = selectedParent() ?: return
    val connection = entry.connection
    val server = if (connection.kind == DbKind.SQLITE) connection.filePath else connection.name
    val question = when {
      entry.isView -> CobaltDbBundle.message("db.explorer.drop.view", entry.text, server)
      entry.type == DbEntry.Type.ITEM && connection.kind != DbKind.SQLITE ->
        CobaltDbBundle.message("db.explorer.drop.item", entry.text, connection.database, server)
      entry.type == DbEntry.Type.ITEM -> CobaltDbBundle.message("db.explorer.drop.database", entry.text, server)
      Ddl.isSystemDatabase(connection.kind, entry.text) -> CobaltDbBundle.message("db.explorer.drop.system", entry.text, server)
      else -> CobaltDbBundle.message("db.explorer.drop.database", entry.text, server)
    }
    val options = arrayOf(CobaltDbBundle.message("db.explorer.drop.confirm"), CobaltDbBundle.message("db.cancel"))
    // Enter must not drop anything, so Cancel is the default button.
    val answer = Messages.showDialog(project, question, menuTitle("db.explorer.drop"), options, 1, Messages.getWarningIcon())
    if (answer != 0) return
    if (entry.type == DbEntry.Type.ITEM) {
      execute(parent, connection, Ddl.dropItem(connection, DbItem(entry.text, entry.isView)))
      return
    }
    // PostgreSQL cannot drop the database of the session.
    val config = if (connection.kind == DbKind.POSTGRES) parent.connection else connection
    execute(parent, config, Ddl.dropDatabase(connection))
  }

  private fun execute(entry: DbEntry, config: DbConnectionConfig, statement: String) =
    runInBackground(this, { Messages.showErrorDialog(project, it, config.name) }, { runNow(config, statement) }) { reload(entry) }

  /** Call on a background thread. */
  private fun runNow(connection: DbConnectionConfig, statement: String) {
    val config = store.refresh(connection) ?: error(CobaltDbBundle.message("db.toolwindow.connection.deleted"))
    clientFor(config.kind).execute(config, store.getPassword(config.id), statement)
  }

  private fun openSelected() {
    val entry = selected() ?: return
    if (entry.type == DbEntry.Type.ITEM) openItem(project, tree, entry.connection, entry.text)
    else tree.selectionPath?.let { if (tree.isExpanded(it)) tree.collapsePath(it) else tree.expandPath(it) }
  }

  private fun newConsole() {
    val entry = selected() ?: return
    val kind = entry.connection.kind
    val text = if (entry.type == DbEntry.Type.ITEM) clientFor(kind).defaultQueryForItem(entry.connection, entry.text) else kind.sampleQuery
    openConsole(project, entry.connection, text)
  }

  private fun addConnection() = showDialog(DbConnectionDialog(project))

  private fun editConnection() {
    val id = selected()?.connection?.id ?: return
    val current = store.listConnections().firstOrNull { it.id == id } ?: return
    runInBackground(this, {}, { store.getPassword(id) }) { showDialog(DbConnectionDialog(project, current, it)) }
  }

  private fun showDialog(dialog: DbConnectionDialog) {
    if (!dialog.showAndGet()) return
    val config = dialog.toConfig()
    val password = dialog.password()
    runInBackground(this, {}, { store.saveConnection(config, password) }, ::reloadConnections)
  }

  private fun deleteConnection() {
    val current = selected()?.connection ?: return
    val answer = Messages.showYesNoDialog(
      project,
      CobaltDbBundle.message("db.toolwindow.confirm.delete", current.name),
      CobaltDbBundle.message("db.toolwindow.confirm.delete.title"),
      Messages.getQuestionIcon(),
    )
    if (answer != Messages.YES) return
    ApplicationManager.getApplication().executeOnPooledThread {
      store.deleteConnection(current.id)
      DbQueryStore.getInstance().clearHistory(current.id)
      SwingUtilities.invokeLater { reloadConnections() }
    }
  }

  private inner class EntryRenderer : ColoredTreeCellRenderer() {
    override fun customizeCellRenderer(tree: JTree, value: Any?, selected: Boolean, expanded: Boolean, leaf: Boolean, row: Int, hasFocus: Boolean) {
      val entry = (value as DefaultMutableTreeNode).userObject as? DbEntry ?: return
      icon = iconOf(entry)
      val attributes = when (entry.type) {
        DbEntry.Type.ERROR -> SimpleTextAttributes.ERROR_ATTRIBUTES
        DbEntry.Type.MESSAGE -> SimpleTextAttributes.GRAYED_ATTRIBUTES
        else -> SimpleTextAttributes.REGULAR_ATTRIBUTES
      }
      append(entry.text, attributes)
      if (entry.detail.isNotEmpty()) append("  ${entry.detail}", SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES)
      toolTipText = if (entry.type == DbEntry.Type.ERROR) entry.text else null
    }

    private fun iconOf(entry: DbEntry): Icon? = when (entry.type) {
      DbEntry.Type.CONNECTION -> AllIcons.Nodes.DataSchema
      DbEntry.Type.DATABASE -> AllIcons.Nodes.Folder
      DbEntry.Type.ITEM -> if (entry.isView) AllIcons.Actions.Show else AllIcons.Nodes.DataTables
      DbEntry.Type.COLUMN -> AllIcons.Nodes.DataColumn
      DbEntry.Type.MESSAGE, DbEntry.Type.ERROR -> null
    }
  }
}
