package dev.cobalt.db.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAwareToggleAction
import com.intellij.openapi.project.Project
import com.intellij.ui.ColoredTreeCellRenderer
import com.intellij.ui.JBColor
import com.intellij.ui.RoundedLineBorder
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.ui.treeStructure.Tree
import com.intellij.util.ui.JBUI
import dev.cobalt.db.CobaltDbBundle
import dev.cobalt.db.client.ExtendedJson
import dev.cobalt.db.client.MongoWireClient
import dev.cobalt.db.client.bsonTypeName
import dev.cobalt.db.client.displayText
import dev.cobalt.db.model.DbQueryResult
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.Color
import java.awt.Dimension
import java.awt.Rectangle
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JTree
import javax.swing.Scrollable
import javax.swing.event.TreeExpansionEvent
import javax.swing.event.TreeExpansionListener
import javax.swing.tree.DefaultMutableTreeNode
import javax.swing.tree.DefaultTreeModel

private const val MAX_VALUE_CHARS = 300

private typealias Document = Map<String, Any?>

internal class DocumentActions(val edit: (Document) -> Unit, val clone: (Document) -> Unit, val delete: (Document) -> Unit)

private enum class ViewMode(val textKey: String, val icon: Icon) {
  LIST("db.mongo.view.list", AllIcons.Actions.ListFiles),
  JSON("db.mongo.view.json", AllIcons.FileTypes.Json),
  TABLE("db.mongo.view.table", AllIcons.Nodes.DataTables),
}

/** Shows documents as cards, as JSON or as a table. Without [actions], the cards are read-only. */
internal class DocumentsView(project: Project, parent: Disposable, private val actions: DocumentActions?) :
  JBPanel<DocumentsView>(CardLayout()) {

  private val cards = CardsPanel()
  private val jsonField = createCodeField(project, "", "json", parent, isViewer = true)
  private val grid = ResultGrid(project)
  private var documents = emptyList<Document>()
  private var mode = ViewMode.LIST

  val modeActions: List<DumbAwareToggleAction> = ViewMode.entries.map(::ModeAction)

  init {
    add(JBScrollPane(cards).apply { border = JBUI.Borders.empty() }, ViewMode.LIST.name)
    add(jsonField, ViewMode.JSON.name)
    add(JBScrollPane(grid), ViewMode.TABLE.name)
  }

  fun show(documents: List<Document>) {
    this.documents = documents
    showDocuments()
  }

  fun toResult(): DbQueryResult = MongoWireClient.toResult(documents, elapsedMs = 0)

  private fun showDocuments() {
    when (mode) {
      ViewMode.LIST -> {
        cards.removeAll()
        documents.forEach { cards.add(DocumentCard(it, actions)) }
        cards.revalidate()
        cards.repaint()
        cards.scrollRectToVisible(Rectangle(0, 0, 1, 1))
      }
      ViewMode.JSON -> jsonField.text = ExtendedJson.pretty(documents)
      ViewMode.TABLE -> grid.show(toResult().let { it.copy(rows = documents.map { document -> it.columns.map { name -> cellText(document, name) } }) })
    }
    (layout as CardLayout).show(this, mode.name)
  }

  /** An array or an object stays complete, because a double-click on the cell shows this text. */
  private fun cellText(document: Document, name: String): String {
    val value = document[name]
    return when {
      name !in document -> ""
      value is List<*> || bsonTypeName(value) == "Object" -> ExtendedJson.compact(value)
      else -> displayText(value)
    }
  }

  private inner class ModeAction(private val target: ViewMode) : DumbAwareToggleAction(CobaltDbBundle.message(target.textKey), null, target.icon) {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT
    override fun isSelected(e: AnActionEvent): Boolean = mode == target
    override fun setSelected(e: AnActionEvent, state: Boolean) {
      mode = target
      showDocuments()
    }
  }
}

/** Follows the width of the scroll pane. */
private class CardsPanel : JBPanel<CardsPanel>(VerticalLayout(JBUI.scale(8))), Scrollable {
  init {
    border = JBUI.Borders.empty(8)
  }

  override fun getPreferredScrollableViewportSize(): Dimension = preferredSize
  override fun getScrollableUnitIncrement(visibleRect: Rectangle, orientation: Int, direction: Int): Int = JBUI.scale(20)
  override fun getScrollableBlockIncrement(visibleRect: Rectangle, orientation: Int, direction: Int): Int = visibleRect.height
  override fun getScrollableTracksViewportWidth(): Boolean = true
  override fun getScrollableTracksViewportHeight(): Boolean = false
}

private class Field(val name: String, val value: Any?)

private class DocumentCard(document: Document, actions: DocumentActions?) : JBPanel<DocumentCard>(BorderLayout()) {
  init {
    border = JBUI.Borders.compound(RoundedLineBorder(JBColor.border(), JBUI.scale(8)), JBUI.Borders.empty(6))
    val root = DefaultMutableTreeNode()
    addFields(root, document.entries.map { (name, value) -> Field(name, value) })
    val tree = Tree(DefaultTreeModel(root)).apply {
      isRootVisible = false
      showsRootHandles = true
      isOpaque = false
      cellRenderer = FieldRenderer()
      accessibleContext.accessibleName = ExtendedJson.compact(document["_id"])
    }
    tree.addTreeExpansionListener(object : TreeExpansionListener {
      override fun treeExpanded(event: TreeExpansionEvent) = revalidate()
      override fun treeCollapsed(event: TreeExpansionEvent) = revalidate()
    })
    add(tree, BorderLayout.CENTER)
    add(createActions(document, actions), BorderLayout.EAST)
  }

  private fun createActions(document: Document, actions: DocumentActions?): JComponent {
    val copy = DbAction("db.mongo.copy", AllIcons.Actions.Copy) { ResultExporter.copyToClipboard(ExtendedJson.pretty(document)) }
    // Without an _id, for example because of a projection, the server cannot find the document again.
    val hasId = "_id" in document
    val all = if (actions == null) listOf(copy) else listOf(
      DbAction("db.mongo.edit", AllIcons.Actions.Edit, { hasId }) { actions.edit(document) },
      copy,
      DbAction("db.mongo.clone", AllIcons.Actions.AddFile) { actions.clone(document) },
      DbAction("db.mongo.delete", AllIcons.Actions.GC, { hasId }) { actions.delete(document) },
    )
    val toolbar = createToolbar("CobaltDbDocument", this, all).component.apply {
      isOpaque = false
      border = JBUI.Borders.empty()
    }
    return borderPanel(north = toolbar).apply { isOpaque = false }
  }

  private fun addFields(parent: DefaultMutableTreeNode, fields: List<Field>) {
    for (field in fields) {
      val node = DefaultMutableTreeNode(field)
      parent.add(node)
      val value = field.value
      if (value is List<*>) addFields(node, value.mapIndexed { index, item -> Field(index.toString(), item) })
      else if (value is Map<*, *> && bsonTypeName(value) == "Object") addFields(node, value.map { (key, item) -> Field(key.toString(), item) })
    }
  }
}

private class FieldRenderer : ColoredTreeCellRenderer() {
  override fun customizeCellRenderer(tree: JTree, value: Any?, selected: Boolean, expanded: Boolean, leaf: Boolean, row: Int, hasFocus: Boolean) {
    val field = (value as DefaultMutableTreeNode).userObject as? Field ?: return
    append(field.name, SimpleTextAttributes.REGULAR_BOLD_ATTRIBUTES)
    append(" : ", SimpleTextAttributes.GRAYED_ATTRIBUTES)
    append(displayText(field.value).take(MAX_VALUE_CHARS), attributesOf(field.value))
    toolTipText = bsonTypeName(field.value)
  }

  private fun attributesOf(value: Any?): SimpleTextAttributes = when (bsonTypeName(value)) {
    "String" -> STRING
    "Int32", "Int64", "Double", "Decimal128" -> NUMBER
    "Boolean" -> BOOLEAN
    "Date", "Timestamp" -> DATE
    "ObjectId", "UUID" -> ID
    else -> SimpleTextAttributes.GRAYED_ATTRIBUTES
  }

  private companion object {
    val STRING = plain(Color(0x147A4B), Color(0x8BE09C))
    val NUMBER = plain(Color(0xB45309), Color(0xF2B86B))
    val BOOLEAN = plain(Color(0x1D4ED8), Color(0x6BA8FF))
    val DATE = plain(Color(0x6D28D9), Color(0xB69BFF))
    val ID = plain(Color(0xB42318), Color(0xFF9B8E))

    fun plain(light: Color, dark: Color) = SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, JBColor(light, dark))
  }
}

/** Edits a document as text. */
internal fun documentDialog(project: Project, titleKey: String, text: String, save: (Any?) -> Unit): TextDialog =
  TextDialog(project, CobaltDbBundle.message(titleKey), text, "json", "db.mongo.save") { save(ExtendedJson.parse(it)) }
