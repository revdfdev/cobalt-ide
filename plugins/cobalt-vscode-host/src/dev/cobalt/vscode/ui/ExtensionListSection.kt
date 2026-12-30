package dev.cobalt.vscode.ui

import com.intellij.openapi.ui.JBPopupMenu
import com.intellij.openapi.util.NlsContexts
import com.intellij.ui.CollectionListModel
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBPanel
import com.intellij.ui.hover.ListHoverListener
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.Font
import java.awt.Point
import java.awt.event.InputEvent
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.KeyStroke
import javax.swing.ListSelectionModel
import javax.swing.SwingUtilities

private const val ACTION_WIDTH = 72
private const val ACTION_HEIGHT = 26

/** A title with a counter and the list of extensions below it. */
internal class ExtensionListSection(
  @NlsContexts.Label title: String,
  @NlsContexts.StatusText emptyText: String,
  renderer: ExtensionListCellRenderer,
  private val runMainAction: (ExtensionItem) -> Unit,
  private val runRowAction: (ExtensionItem, Point, JBList<ExtensionItem>) -> Unit,
  private val createMenu: (ExtensionItem) -> JBPopupMenu,
) : JBPanel<ExtensionListSection>(BorderLayout()) {
  private val model = CollectionListModel<ExtensionItem>()
  private val counter = JBLabel("0").apply { foreground = JBUI.CurrentTheme.Label.disabledForeground() }
  private val list = JBList(model)

  init {
    list.cellRenderer = renderer
    list.selectionMode = ListSelectionModel.SINGLE_SELECTION
    list.emptyText.text = emptyText
    list.setExpandableItemsEnabled(false)
    list.accessibleContext.accessibleName = title
    ListHoverListener.DEFAULT.addTo(list)
    list.addMouseListener(RowMouseListener())
    onKey(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, 0)) { runMainAction(it) }
    onKey(KeyStroke.getKeyStroke(KeyEvent.VK_CONTEXT_MENU, 0), ::showMenuBelow)
    onKey(KeyStroke.getKeyStroke(KeyEvent.VK_F10, InputEvent.SHIFT_DOWN_MASK), ::showMenuBelow)

    add(JBPanel<JBPanel<*>>(BorderLayout()).apply {
      border = JBUI.Borders.empty(6, 8)
      add(JBLabel(title).apply { font = font.deriveFont(Font.BOLD) }, BorderLayout.WEST)
      add(counter, BorderLayout.EAST)
    }, BorderLayout.NORTH)
    add(list, BorderLayout.CENTER)
  }

  val items: List<ExtensionItem> get() = model.items

  fun setItems(items: List<ExtensionItem>) {
    val selectedId = list.selectedValue?.id
    model.replaceAll(items)
    counter.text = items.size.toString()
    list.selectedIndex = items.indexOfFirst { it.id == selectedId }
  }

  fun repaintRows() {
    list.repaint()
  }

  private fun onKey(key: KeyStroke, action: (ExtensionItem) -> Unit) {
    list.registerKeyboardAction({ list.selectedValue?.let(action) }, key, WHEN_FOCUSED)
  }

  private fun showMenuBelow(item: ExtensionItem) {
    val bounds = list.getCellBounds(list.selectedIndex, list.selectedIndex) ?: return
    createMenu(item).show(list, bounds.x, bounds.y + bounds.height)
  }

  private inner class RowMouseListener : MouseAdapter() {
    override fun mousePressed(e: MouseEvent) = showMenuIfRequested(e)

    override fun mouseReleased(e: MouseEvent) = showMenuIfRequested(e)

    override fun mouseClicked(e: MouseEvent) {
      if (!SwingUtilities.isLeftMouseButton(e)) return
      val item = itemAt(e.point) ?: return
      if (isInActionArea(e.point)) runRowAction(item, e.point, list)
      else if (e.clickCount == 2) runMainAction(item)
    }

    private fun showMenuIfRequested(e: MouseEvent) {
      if (!e.isPopupTrigger) return
      val item = itemAt(e.point) ?: return
      list.selectedIndex = list.locationToIndex(e.point)
      createMenu(item).show(list, e.x, e.y)
    }

    private fun itemAt(point: Point): ExtensionItem? {
      val index = list.locationToIndex(point)
      if (index < 0 || !list.getCellBounds(index, index).contains(point)) return null
      return model.getElementAt(index)
    }

    private fun isInActionArea(point: Point): Boolean {
      val index = list.locationToIndex(point)
      val bounds = list.getCellBounds(index, index)
      return point.x >= bounds.x + bounds.width - JBUI.scale(ACTION_WIDTH) && point.y >= bounds.y + bounds.height - JBUI.scale(ACTION_HEIGHT)
    }
  }
}
