package dev.cobalt.vscode.ui

import com.intellij.icons.AllIcons
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.ui.hover.ListHoverListener
import com.intellij.util.ui.GraphicsUtil
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.Color
import java.awt.Component
import java.awt.Dimension
import java.awt.Font
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.Image
import java.awt.RenderingHints
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.ListCellRenderer

/** The text or icon at the right side of a row. A click on it runs the main action of the row. */
internal data class RowState(val badge: String?, val actionText: String?, val actionIcon: Icon?)

/** Shows an extension as VS Code does: the icon, the name, the description and the publisher. */
internal class ExtensionListCellRenderer(
  private val icons: ExtensionIcons,
  private val rowState: (ExtensionItem) -> RowState,
) : ListCellRenderer<ExtensionItem> {
  private val image = ImageComponent()
  private val nameLabel = plainLabel().apply { font = font.deriveFont(Font.BOLD) }
  private val badgeLabel = plainLabel()
  private val descriptionLabel = plainLabel()
  private val publisherLabel = plainLabel()
  private val actionLabel = plainLabel()
  private val row = JBPanel<JBPanel<*>>(BorderLayout(JBUI.scale(10), 0)).apply {
    border = JBUI.Borders.empty(6, 8)
    add(image, BorderLayout.WEST)
    add(JBPanel<JBPanel<*>>(BorderLayout()).apply {
      isOpaque = false
      add(line(nameLabel, badgeLabel), BorderLayout.NORTH)
      add(descriptionLabel, BorderLayout.CENTER)
      add(line(publisherLabel, actionLabel), BorderLayout.SOUTH)
    }, BorderLayout.CENTER)
  }

  override fun getListCellRendererComponent(list: JList<out ExtensionItem>, value: ExtensionItem, index: Int, isSelected: Boolean, hasFocus: Boolean): Component {
    val state = rowState(value)
    val foreground = UIUtil.getListForeground(isSelected, list.hasFocus())
    val secondary = if (isSelected && list.hasFocus()) foreground else UIUtil.getContextHelpForeground()
    row.background = when {
      isSelected -> UIUtil.getListSelectionBackground(list.hasFocus())
      ListHoverListener.getHoveredIndex(list) == index -> JBUI.CurrentTheme.List.Hover.background(true)
      else -> list.background
    }
    image.image = icons.get(value)
    show(nameLabel, value.displayName, foreground)
    show(badgeLabel, state.badge.orEmpty(), secondary)
    show(descriptionLabel, value.description.ifBlank { " " }, foreground)
    show(publisherLabel, value.publisher, secondary)
    show(actionLabel, state.actionText.orEmpty(), JBUI.CurrentTheme.Link.Foreground.ENABLED)
    actionLabel.icon = state.actionIcon
    row.accessibleContext.accessibleName = listOfNotNull(value.displayName, state.badge, value.publisher).joinToString()
    return row
  }

  private fun show(label: JBLabel, text: String, color: Color) {
    label.text = text
    label.foreground = color
  }

  private fun line(left: JComponent, right: JComponent) = JBPanel<JBPanel<*>>(BorderLayout(JBUI.scale(6), 0)).apply {
    isOpaque = false
    add(left, BorderLayout.CENTER)
    add(right, BorderLayout.EAST)
  }

  /** The texts come from the package, so Swing must not read them as HTML. */
  private fun plainLabel() = JBLabel().apply { putClientProperty("html.disable", true) }

  private class ImageComponent : JComponent() {
    var image: Image? = null

    override fun getPreferredSize(): Dimension = JBUI.size(EXTENSION_ICON_SIZE)

    override fun paintComponent(g: Graphics) {
      val side = JBUI.scale(EXTENSION_ICON_SIZE)
      val y = (height - side) / 2
      val currentImage = image
      if (currentImage == null) {
        val icon = AllIcons.Nodes.Plugin
        icon.paintIcon(this, g, (side - icon.iconWidth) / 2, y + (side - icon.iconHeight) / 2)
        return
      }
      val g2 = g.create() as Graphics2D
      try {
        GraphicsUtil.setupAntialiasing(g2)
        g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        g2.drawImage(currentImage, 0, y, side, side, null)
      }
      finally {
        g2.dispose()
      }
    }
  }
}
