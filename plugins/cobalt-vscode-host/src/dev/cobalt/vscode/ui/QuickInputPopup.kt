package dev.cobalt.vscode.ui

import com.google.gson.JsonObject
import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.JBPopupListener
import com.intellij.openapi.ui.popup.LightweightWindowEvent
import com.intellij.openapi.util.NlsSafe
import com.intellij.ui.CollectionListModel
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.SeparatorWithText
import com.intellij.ui.SimpleColoredComponent
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBPasswordField
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.ui.components.TextComponentEmptyText
import com.intellij.ui.components.panels.HorizontalLayout
import com.intellij.ui.components.panels.VerticalLayout
import com.intellij.util.concurrency.annotations.RequiresEdt
import com.intellij.util.ui.ComponentWithEmptyText
import com.intellij.util.ui.JBDimension
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.cobalt.vscode.CobaltVsCodeBundle
import dev.cobalt.vscode.exthost.objects
import dev.cobalt.vscode.exthost.string
import java.awt.BorderLayout
import java.awt.Component
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.util.function.Predicate
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.JTextField
import javax.swing.ListCellRenderer
import javax.swing.ListSelectionModel
import javax.swing.event.DocumentEvent
import javax.swing.text.JTextComponent

private const val POPUP_WIDTH = 560
private const val POPUP_HEIGHT = 360
private const val FIELD_COLUMNS = 44
private const val VISIBLE_ROWS = 12

internal data class QuickInputItem(
  val handle: Int,
  val label: @NlsSafe String,
  val description: @NlsSafe String,
  val detail: @NlsSafe String,
  val isPicked: Boolean,
  val isAlwaysShown: Boolean,
  val separator: @NlsSafe String?,
)

/** The items that match the [text], in their order. Each word must occur. A filtered list shows no separators, as in VS Code. */
internal fun filterItems(items: List<QuickInputItem>, text: String): List<QuickInputItem> {
  val words = text.split(' ').filter { it.isNotBlank() }
  if (words.isEmpty()) return items
  return items.filter { item -> item.isAlwaysShown || words.all { word -> listOf(item.label, item.description, item.detail).any { it.contains(word, ignoreCase = true) } } }
    .map { it.copy(separator = null) }
}

/** The input field of VS Code at the top of the window, with or without a list. The user can open it again after it closes. */
internal class QuickInputPopup(private val project: Project, private val hasList: Boolean, private val listener: Listener) : Disposable {
  internal interface Listener {
    fun valueChanged(text: String) {}
    fun activeChanged(handles: List<Int>) {}
    fun checkedChanged(handles: List<Int>) {}
    fun buttonPressed(handle: Int) {}
    fun accepted(popup: QuickInputPopup)
    fun hidden()
  }

  private var popup: JBPopup? = null
  private var title: @NlsSafe String = ""
  private var isDisposed = false
  private var picksMany = false
  private var closesOnFocusLoss = true
  private var isUpdating = false
  private var items = emptyList<QuickInputItem>()
  private val checkedHandles = LinkedHashSet<Int>()
  private val model = CollectionListModel<QuickInputItem>()
  private var input: JTextField = JBTextField()
  private val prompt = JBLabel().apply { isVisible = false }
  private val problem = JBLabel().apply {
    isVisible = false
    foreground = UIUtil.getErrorForeground()
  }
  private val buttons = JBPanel<JBPanel<*>>(HorizontalLayout(JBUI.scale(8))).apply { isVisible = false }
  private val list = JBList(model).apply {
    selectionMode = ListSelectionModel.SINGLE_SELECTION
    visibleRowCount = VISIBLE_ROWS
    isFocusable = false
    cellRenderer = ItemRenderer()
    emptyText.text = CobaltVsCodeBundle.message("vscode.pick.empty")
    addListSelectionListener { event -> if (!event.valueIsAdjusting && !isUpdating) sendActive() }
    addMouseListener(object : MouseAdapter() {
      override fun mouseClicked(e: MouseEvent) {
        val index = locationToIndex(e.point)
        if (index < 0 || !getCellBounds(index, index).contains(e.point)) return
        selectedIndex = index
        if (picksMany) toggle() else listener.accepted(this@QuickInputPopup)
      }
    })
  }

  val text: String
    get() = when (val current = input) {
      is JBPasswordField -> String(current.password)
      else -> current.text
    }

  /** The checked items, or the item with the focus. */
  fun selectedHandles(): List<Int> = when {
    !hasList -> emptyList()
    picksMany -> items.map { it.handle }.filter { it in checkedHandles }
    else -> listOfNotNull(list.selectedValue?.handle)
  }

  @RequiresEdt
  fun setItems(newItems: List<QuickInputItem>) {
    val active = list.selectedValue?.handle
    items = newItems
    checkedHandles.clear()
    checkedHandles.addAll(newItems.filter { it.isPicked }.map { it.handle })
    showItems(active)
  }

  /** Changes only the options that are present. */
  @RequiresEdt
  fun setOptions(options: JsonObject) {
    if (options.get("password")?.asBoolean == true && input !is JBPasswordField) input = JBPasswordField()
    options.string("title")?.let {
      title = it
      popup?.setCaption(it)
    }
    (options.string("placeHolder") ?: options.string("placeholder"))?.let {
      (input as ComponentWithEmptyText).emptyText.text = it
      input.putClientProperty(TextComponentEmptyText.STATUS_VISIBLE_FUNCTION, Predicate<JTextComponent> { field -> field.document.length == 0 })
    }
    options.string("prompt")?.let { showText(prompt, it) }
    if (options.has("validationMessage")) setProblem(options.string("validationMessage"))
    (options.get("ignoreFocusLost") ?: options.get("ignoreFocusOut"))?.takeIf { it.isJsonPrimitive }?.let { closesOnFocusLoss = !it.asBoolean }
    (options.get("canPickMany") ?: options.get("canSelectMany"))?.takeIf { it.isJsonPrimitive }?.let { picksMany = it.asBoolean }
    options.get("enabled")?.takeIf { it.isJsonPrimitive }?.let { input.isEnabled = it.asBoolean }
    options.get("busy")?.takeIf { it.isJsonPrimitive }?.let { list.setPaintBusy(it.asBoolean) }
    options.string("value")?.let { value ->
      if (value != text) {
        isUpdating = true
        input.text = value
        isUpdating = false
        showItems(list.selectedValue?.handle)
      }
      val selection = options.getAsJsonArray("valueSelection")
      if (selection != null && selection.size() == 2) input.select(selection[0].asInt, selection[1].asInt)
      else input.selectAll()
    }
    options.getAsJsonArray("activeItems")?.firstOrNull()?.let { showItems(it.asInt) }
    options.getAsJsonArray("selectedItems")?.let { handles ->
      checkedHandles.clear()
      checkedHandles.addAll(handles.map { it.asInt })
      list.repaint()
    }
    if (options.has("buttons")) setButtons(options.objects("buttons"))
  }

  @RequiresEdt
  fun setProblem(text: @NlsSafe String?) = showText(problem, text.orEmpty())

  @RequiresEdt
  fun show() {
    if (popup != null || isDisposed || project.isDisposed) return
    input.document.addDocumentListener(fieldListener)
    input.addKeyListener(keys)
    val newPopup = JBPopupFactory.getInstance().createComponentPopupBuilder(createPanel(), input)
      .setTitle(title.ifEmpty { null })
      .setRequestFocus(true)
      .setFocusable(true)
      .setMovable(true)
      .setResizable(true)
      .setCancelOnClickOutside(closesOnFocusLoss)
      .setCancelOnWindowDeactivation(false)
      .setCancelKeyEnabled(true)
      .createPopup()
    popup = newPopup
    newPopup.addListener(object : JBPopupListener {
      override fun onClosed(event: LightweightWindowEvent) {
        input.document.removeDocumentListener(fieldListener)
        input.removeKeyListener(keys)
        popup = null
        listener.hidden()
      }
    })
    showItems(list.selectedValue?.handle)
    newPopup.showCenteredInCurrentWindow(project)
    if (hasList) sendActive()
  }

  @RequiresEdt
  fun close() {
    popup?.cancel()
  }

  override fun dispose() {
    isDisposed = true
    close()
  }

  private val fieldListener = object : DocumentAdapter() {
    override fun textChanged(e: DocumentEvent) {
      if (isUpdating) return
      listener.valueChanged(text)
      showItems(null)
      sendActive()
    }
  }

  private val keys = object : KeyAdapter() {
    override fun keyPressed(e: KeyEvent) {
      when {
        e.keyCode == KeyEvent.VK_ENTER -> listener.accepted(this@QuickInputPopup)
        !hasList -> return
        e.keyCode == KeyEvent.VK_DOWN -> move(1)
        e.keyCode == KeyEvent.VK_UP -> move(-1)
        e.keyCode == KeyEvent.VK_PAGE_DOWN -> move(VISIBLE_ROWS)
        e.keyCode == KeyEvent.VK_PAGE_UP -> move(-VISIBLE_ROWS)
        e.keyCode == KeyEvent.VK_SPACE && picksMany && input.text.isEmpty() -> toggle()
        else -> return
      }
      e.consume()
    }

    override fun keyTyped(e: KeyEvent) {
      if (hasList && picksMany && e.keyChar == ' ' && input.text.isEmpty()) e.consume()
    }
  }

  private fun createPanel() = JBPanel<JBPanel<*>>(BorderLayout(0, JBUI.scale(6))).apply {
    border = JBUI.Borders.empty(8)
    add(JBPanel<JBPanel<*>>(VerticalLayout(JBUI.scale(4))).apply {
      add(input)
      add(prompt)
      add(problem)
      add(buttons)
    }, BorderLayout.NORTH)
    if (hasList) add(JBScrollPane(list).apply { border = JBUI.Borders.empty() }, BorderLayout.CENTER)
    if (hasList) preferredSize = JBDimension(POPUP_WIDTH, POPUP_HEIGHT) else input.columns = FIELD_COLUMNS
  }

  private fun move(step: Int) {
    if (model.isEmpty) return
    val last = model.size - 1
    val next = when (val index = list.selectedIndex + step) {
      -1 -> last
      last + 1 -> 0
      else -> index.coerceIn(0, last)
    }
    list.selectedIndex = next
    list.ensureIndexIsVisible(next)
  }

  private fun toggle() {
    val handle = list.selectedValue?.handle ?: return
    if (!checkedHandles.remove(handle)) checkedHandles.add(handle)
    list.repaint()
    listener.checkedChanged(selectedHandles())
  }

  private fun showItems(activeHandle: Int?) {
    if (!hasList) return
    isUpdating = true
    model.replaceAll(filterItems(items, text))
    val index = model.items.indexOfFirst { it.handle == activeHandle }.coerceAtLeast(0)
    if (!model.isEmpty) {
      list.selectedIndex = index
      list.ensureIndexIsVisible(index)
    }
    isUpdating = false
  }

  private fun sendActive() {
    if (popup != null) listener.activeChanged(listOfNotNull(list.selectedValue?.handle))
  }

  private fun setButtons(newButtons: List<JsonObject>) {
    buttons.removeAll()
    for (button in newButtons) {
      val handle = button.get("handle").asInt
      val name = button.string("tooltip") ?: CobaltVsCodeBundle.message(if (handle < 0) "vscode.pick.back" else "vscode.pick.action")
      buttons.add(ActionLink(name) { listener.buttonPressed(handle) })
    }
    buttons.isVisible = newButtons.isNotEmpty()
  }

  private fun showText(label: JBLabel, text: @NlsSafe String) {
    label.text = text
    label.isVisible = text.isNotEmpty()
    label.parent?.revalidate()
    if (!hasList) popup?.pack(false, true)
  }

  private inner class ItemRenderer : JBPanel<ItemRenderer>(BorderLayout()), ListCellRenderer<QuickInputItem> {
    private val separator = SeparatorWithText()
    private val checkBox = JBCheckBox().apply { isOpaque = false }
    private val line = SimpleColoredComponent().apply { isOpaque = false }
    private val detail = SimpleColoredComponent().apply { isOpaque = false }
    private val row = JBPanel<JBPanel<*>>(BorderLayout()).apply {
      border = JBUI.Borders.empty(3, 6)
      add(checkBox, BorderLayout.WEST)
      add(JBPanel<JBPanel<*>>(VerticalLayout(0)).apply {
        isOpaque = false
        add(line)
        add(detail)
      }, BorderLayout.CENTER)
    }

    init {
      isOpaque = false
      add(separator, BorderLayout.NORTH)
      add(row, BorderLayout.CENTER)
    }

    override fun getListCellRendererComponent(list: JList<out QuickInputItem>, value: QuickInputItem, index: Int, isSelected: Boolean, cellHasFocus: Boolean): Component {
      val foreground = UIUtil.getListForeground(isSelected, true)
      val grayed = if (isSelected) SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, foreground) else SimpleTextAttributes.GRAYED_ATTRIBUTES
      row.background = UIUtil.getListBackground(isSelected, true)
      separator.caption = value.separator
      separator.isVisible = value.separator != null
      checkBox.isVisible = picksMany
      checkBox.isSelected = value.handle in checkedHandles
      line.clear()
      line.append(value.label, SimpleTextAttributes(SimpleTextAttributes.STYLE_PLAIN, foreground))
      if (value.description.isNotEmpty()) line.append("  ${value.description}", grayed)
      detail.clear()
      detail.append(value.detail, grayed)
      detail.isVisible = value.detail.isNotEmpty()
      setAccessibleName(this, listOf(value.label, value.description, value.detail).filter { it.isNotEmpty() }.joinToString(", "))
      return this
    }
  }
}

/** Inside a component, `accessibleContext` is the field, and it is empty until the first call of the getter. */
private fun setAccessibleName(component: JComponent, name: @NlsSafe String) {
  component.accessibleContext.accessibleName = name
}
