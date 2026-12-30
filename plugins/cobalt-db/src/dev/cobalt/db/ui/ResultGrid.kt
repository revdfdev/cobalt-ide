package dev.cobalt.db.ui

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.ui.ColoredTableCellRenderer
import com.intellij.ui.JBColor
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.awt.RelativePoint
import com.intellij.ui.table.JBTable
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.cobalt.db.CobaltDbBundle
import dev.cobalt.db.client.EditableTable
import dev.cobalt.db.client.RowChange
import dev.cobalt.db.model.DbQueryResult
import dev.cobalt.db.model.SQL_NULL
import java.awt.Dimension
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.math.BigDecimal
import java.util.EventObject
import javax.swing.JTable
import javax.swing.JTextField
import javax.swing.ListSelectionModel
import javax.swing.SwingUtilities
import javax.swing.table.AbstractTableModel
import javax.swing.table.TableRowSorter

private const val SAMPLE_ROWS = 50
private const val MIN_COLUMN_WIDTH = 76
private const val MAX_COLUMN_WIDTH = 360
private const val MAX_INLINE_CHARS = 200
private val LINE_BREAK = Regex("\r\n|\r|\n")

private val NEW_BACKGROUND = JBColor(0xDDF3E0, 0x26402D)
private val CHANGED_BACKGROUND = JBColor(0xD9E8FC, 0x263B57)
private val DELETED_ATTRIBUTES = SimpleTextAttributes(SimpleTextAttributes.STYLE_STRIKEOUT, UIUtil.getInactiveTextColor())

/** The cell of a new row that gets its default value from the server. */
private object DefaultValue {
  override fun toString(): String = "<default>"
}

private enum class CellState { SAME, CHANGED, NEW, DELETED }

/** The rows of a result. With a [table], the model keeps the changes of the user until [changes] goes to the server. */
private class ResultTableModel(private val result: DbQueryResult, private val table: EditableTable?) : AbstractTableModel() {
  /** A new row has no [original]. */
  private class Row(val original: List<String?>?) {
    val changed = LinkedHashMap<Int, String?>()
    var isDeleted = false
  }

  private val rows = result.rows.mapTo(ArrayList(), ::Row)
  private val editableColumns = result.columns.map { name -> table?.columns?.firstOrNull { it.name == name }?.isEditable == true }

  val hasChanges: Boolean
    get() = changeCount > 0

  val changeCount: Int
    get() = rows.count { it.original == null || it.isDeleted || it.changed.isNotEmpty() }

  override fun getRowCount(): Int = rows.size
  override fun getColumnCount(): Int = result.columns.size
  override fun getColumnName(column: Int): String = result.columns[column]
  override fun isCellEditable(row: Int, column: Int): Boolean = editableColumns[column] && !rows[row].isDeleted

  override fun getValueAt(row: Int, column: Int): Any? {
    val current = rows[row]
    return when {
      column in current.changed -> current.changed[column]
      current.original != null -> current.original[column]
      else -> DefaultValue
    }
  }

  /** The editor of a cell calls this function. An empty text leaves a `NULL` or a default value as it is. */
  override fun setValueAt(value: Any?, row: Int, column: Int) {
    if (value == "" && getValueAt(row, column) !is String) return
    change(row, column, value as String?)
  }

  fun change(row: Int, column: Int, value: String?) {
    val current = rows[row]
    if (current.original != null && current.original[column] == value) current.changed.remove(column) else current.changed[column] = value
    fireTableRowsUpdated(row, row)
  }

  fun addRow(): Int {
    rows.add(Row(null))
    fireTableRowsInserted(rows.lastIndex, rows.lastIndex)
    return rows.lastIndex
  }

  fun deleteRows(indices: List<Int>) {
    for (index in indices.sortedDescending()) if (rows[index].original == null) rows.removeAt(index) else rows[index].isDeleted = true
    fireTableDataChanged()
  }

  fun revert() {
    rows.removeAll { it.original == null }
    for (row in rows) {
      row.changed.clear()
      row.isDeleted = false
    }
    fireTableDataChanged()
  }

  fun stateOf(row: Int, column: Int): CellState {
    val current = rows[row]
    return when {
      current.isDeleted -> CellState.DELETED
      current.original == null -> CellState.NEW
      column in current.changed -> CellState.CHANGED
      else -> CellState.SAME
    }
  }

  /** The deleted rows come first, so a new row can use the key of a deleted one. */
  fun changes(): List<RowChange> {
    fun named(values: Map<Int, String?>) = values.mapKeys { result.columns[it.key] }
    val deletes = ArrayList<RowChange>()
    val updates = ArrayList<RowChange>()
    val inserts = ArrayList<RowChange>()
    for (row in rows) {
      val original = row.original?.let { result.columns.zip(it).toMap() }
      when {
        original == null -> inserts.add(RowChange.Insert(named(row.changed)))
        row.isDeleted -> deletes.add(RowChange.Delete(original))
        row.changed.isNotEmpty() -> updates.add(RowChange.Update(original, named(row.changed)))
      }
    }
    return deletes + updates + inserts
  }
}

/** The grid of a result. A double-click edits the cell, or opens its full value if the cell is read-only. */
internal class ResultGrid(private val project: Project) : JBTable() {
  private var content = ResultTableModel(DbQueryResult(emptyList(), emptyList()), null)

  /** Runs after each change of the rows by the user. */
  var onChange: () -> Unit = {}

  /** Nobody can change a cell while a query or a save runs. */
  var isLocked: Boolean = false

  val changeCount: Int
    get() = content.changeCount

  val changes: List<RowChange>
    get() = content.changes()

  init {
    autoResizeMode = AUTO_RESIZE_OFF
    // The name without "set" is an old field of JTable that has no effect.
    setCellSelectionEnabled(true)
    setSelectionMode(ListSelectionModel.MULTIPLE_INTERVAL_SELECTION)
    setShowGrid(true)
    putClientProperty("terminateEditOnFocusLost", true)
    setDefaultRenderer(Any::class.java, CellRenderer())
    addMouseListener(object : MouseAdapter() {
      override fun mousePressed(e: MouseEvent) {
        val row = rowAtPoint(e.point)
        val column = columnAtPoint(e.point)
        if (SwingUtilities.isRightMouseButton(e) && row >= 0 && column >= 0 && !isCellSelected(row, column)) changeSelection(row, column, false, false)
      }

      override fun mouseClicked(e: MouseEvent) {
        val row = rowAtPoint(e.point)
        val column = columnAtPoint(e.point)
        if (e.clickCount != 2 || row < 0 || column < 0 || isCellEditable(row, column)) return
        showValue(getColumnName(column), textAt(row, column) ?: SQL_NULL, e)
      }
    })
  }

  /** The user can change the rows if there is a [table]. */
  fun show(result: DbQueryResult, table: EditableTable? = null) {
    content = ResultTableModel(result, table)
    content.addTableModelListener { onChange() }
    model = content
    rowSorter = TableRowSorter(content).apply {
      repeat(content.columnCount) { setComparator(it, NUMBERS_FIRST) }
    }
    val metrics = getFontMetrics(font)
    for (index in result.columns.indices) {
      val texts = result.rows.take(SAMPLE_ROWS).map { (it[index] ?: SQL_NULL).take(MAX_COLUMN_WIDTH) } + result.columns[index]
      val width = texts.maxOf(metrics::stringWidth) + JBUI.scale(24)
      columnModel.getColumn(index).preferredWidth = width.coerceIn(JBUI.scale(MIN_COLUMN_WIDTH), JBUI.scale(MAX_COLUMN_WIDTH))
    }
  }

  override fun isCellEditable(row: Int, column: Int): Boolean = !isLocked && super.isCellEditable(row, column)

  override fun editCellAt(row: Int, column: Int, event: EventObject?): Boolean {
    if (row in 0..<rowCount && column in 0..<columnCount && isCellEditable(row, column) && needsDialog(textAt(row, column))) {
      val isStart = when (event) {
        is MouseEvent -> event.clickCount == 2
        is KeyEvent -> UIUtil.isReallyTypedEvent(event)
        else -> true
      }
      // The dialog must not open inside the handler of the event.
      if (isStart) SwingUtilities.invokeLater { editValue(row, column) }
      return false
    }
    if (!super.editCellAt(row, column, event)) return false
    // A key replaces the text, as in a spreadsheet.
    if (event is KeyEvent) (editorComponent as? JTextField)?.selectAll()
    return true
  }

  fun finishEditing(): Boolean = cellEditor?.stopCellEditing() ?: true

  fun canEditSelectedCell(): Boolean = selectedRow >= 0 && selectedColumn >= 0 && isCellEditable(selectedRow, selectedColumn)

  fun editSelectedCell() = editValue(selectedRow, selectedColumn)

  fun setSelectedCellsToNull() {
    if (!finishEditing()) return
    // A change does not sort the rows again, so the indices stay correct.
    for (row in selectedRows) for (column in selectedColumns) {
      if (isCellEditable(row, column)) content.change(convertRowIndexToModel(row), convertColumnIndexToModel(column), null)
    }
  }

  fun addRow() {
    if (!finishEditing()) return
    val row = convertRowIndexToView(content.addRow())
    changeSelection(row, 0, false, false)
    requestFocusInWindow()
  }

  fun deleteSelectedRows() {
    cellEditor?.cancelCellEditing()
    content.deleteRows(selectedRows.map(::convertRowIndexToModel))
  }

  fun revert() {
    cellEditor?.cancelCellEditing()
    content.revert()
  }

  private fun textAt(row: Int, column: Int): String? = getValueAt(row, column) as? String

  /** A text field cannot show line breaks. */
  private fun needsDialog(text: String?): Boolean = text != null && (text.length > MAX_INLINE_CHARS || '\n' in text || '\r' in text)

  private fun editValue(row: Int, column: Int) {
    if (!finishEditing()) return
    val original = textAt(row, column).orEmpty()
    val dialog = TextDialog(project, CobaltDbBundle.message("db.table.edit.title", getColumnName(column)), original, "txt", "db.dialog.ok")
    if (!dialog.showAndGet() || !isCellEditable(row, column)) return
    // The editor uses only "\n". Keep the value if the text is the same, and keep Windows line breaks.
    val edited = dialog.text
    val value = when {
      edited == original.replace("\r\n", "\n").replace('\r', '\n') -> original
      "\r\n" in original -> edited.replace("\n", "\r\n")
      else -> edited
    }
    content.change(convertRowIndexToModel(row), convertColumnIndexToModel(column), value)
  }

  private fun showValue(name: String, value: String, event: MouseEvent) {
    val field = createCodeField(project, value, "json", isViewer = true)
    field.preferredSize = Dimension(JBUI.scale(520), JBUI.scale(260))
    JBPopupFactory.getInstance().createComponentPopupBuilder(field, field)
      .setTitle(name)
      .setResizable(true)
      .setMovable(true)
      .setRequestFocus(true)
      .createPopup()
      .show(RelativePoint(event))
  }

  private inner class CellRenderer : ColoredTableCellRenderer() {
    override fun customizeCellRenderer(table: JTable, value: Any?, selected: Boolean, hasFocus: Boolean, row: Int, column: Int) {
      val state = content.stateOf(convertRowIndexToModel(row), convertColumnIndexToModel(column))
      val text = value?.toString() ?: SQL_NULL
      val attributes = when {
        state == CellState.DELETED -> DELETED_ATTRIBUTES
        value !is String || text == "null" -> SimpleTextAttributes.GRAYED_ITALIC_ATTRIBUTES
        else -> SimpleTextAttributes.REGULAR_ATTRIBUTES
      }
      append(text.take(MAX_COLUMN_WIDTH).replace(LINE_BREAK, " ⏎ "), attributes)
      if (selected) return
      if (state == CellState.NEW) background = NEW_BACKGROUND
      if (state == CellState.CHANGED) background = CHANGED_BACKGROUND
    }
  }

  private companion object {
    /** Compares two numbers by value, and other texts by alphabet. */
    val NUMBERS_FIRST: Comparator<Any> = compareBy<Any, BigDecimal?>(nullsLast()) { it.toString().toBigDecimalOrNull() }.thenBy { it.toString() }
  }
}
