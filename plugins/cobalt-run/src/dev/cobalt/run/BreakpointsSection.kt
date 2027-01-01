package dev.cobalt.run

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.project.Project
import com.intellij.ui.CheckboxTree
import com.intellij.ui.CheckboxTreeListener
import com.intellij.ui.CheckedTreeNode
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBLabel
import com.intellij.util.concurrency.annotations.RequiresEdt
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.tree.TreeUtil
import com.intellij.xdebugger.XDebuggerManager
import com.intellij.xdebugger.breakpoints.XBreakpoint
import com.intellij.xdebugger.breakpoints.XBreakpointListener
import com.intellij.xdebugger.breakpoints.XLineBreakpoint
import java.awt.BorderLayout
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JPanel
import javax.swing.JTree
import javax.swing.tree.DefaultTreeModel

/**
 * The Breakpoints section of the Run and Debug view, as in VS Code. It lists every breakpoint of the project.
 * The check box turns a breakpoint on or off, and a double-click opens its line.
 */
internal class BreakpointsSection(private val project: Project) : JPanel(BorderLayout()), Disposable {
  private val root = CheckedTreeNode(null)
  private val tree = CheckboxTree(BreakpointRenderer(), root).apply {
    isRootVisible = false
    emptyText.text = CobaltRunBundle.message("run.debug.breakpoints.empty")
  }

  init {
    add(JBLabel(CobaltRunBundle.message("run.debug.breakpoints.title")).apply {
      font = JBUI.Fonts.label().asBold()
      border = JBUI.Borders.empty(6, 8, 2, 8)
    }, BorderLayout.NORTH)
    add(tree, BorderLayout.CENTER)
    tree.addCheckboxTreeListener(object : CheckboxTreeListener {
      override fun nodeStateChanged(node: CheckedTreeNode) {
        (node.userObject as? XBreakpoint<*>)?.isEnabled = node.isChecked
      }
    })
    tree.addMouseListener(object : MouseAdapter() {
      override fun mouseClicked(event: MouseEvent) {
        if (event.clickCount != 2) return
        val node = tree.getPathForLocation(event.x, event.y)?.lastPathComponent as? CheckedTreeNode ?: return
        (node.userObject as? XBreakpoint<*>)?.sourcePosition?.createNavigatable(project)?.navigate(true)
      }
    })
  }

  /** Follows the changes of the breakpoints. Call it after the section has its disposer. */
  @RequiresEdt
  fun start() {
    project.messageBus.connect(this).subscribe(XBreakpointListener.TOPIC, object : XBreakpointListener<XBreakpoint<*>> {
      override fun breakpointAdded(breakpoint: XBreakpoint<*>) = refreshLater()

      override fun breakpointRemoved(breakpoint: XBreakpoint<*>) = refreshLater()

      override fun breakpointChanged(breakpoint: XBreakpoint<*>) = refreshLater()
    })
    refresh()
  }

  override fun dispose() = Unit

  private fun refreshLater() {
    ApplicationManager.getApplication().invokeLater({ refresh() }, ModalityState.any(), project.disposed)
  }

  @RequiresEdt
  private fun refresh() {
    root.removeAllChildren()
    val breakpoints = XDebuggerManager.getInstance(project).breakpointManager.allBreakpoints
      .filterIsInstance<XLineBreakpoint<*>>()
      .sortedWith(compareBy({ it.fileUrl }, { it.line }))
    for (breakpoint in breakpoints) {
      root.add(CheckedTreeNode(breakpoint).apply { isChecked = breakpoint.isEnabled })
    }
    (tree.model as DefaultTreeModel).reload()
    TreeUtil.expandAll(tree)
  }
}

private class BreakpointRenderer : CheckboxTree.CheckboxTreeCellRenderer() {
  override fun customizeRenderer(tree: JTree, value: Any?, selected: Boolean, expanded: Boolean, leaf: Boolean, row: Int, hasFocus: Boolean) {
    val breakpoint = (value as? CheckedTreeNode)?.userObject as? XLineBreakpoint<*> ?: return
    val fileName = breakpoint.fileUrl.substringAfterLast('/')
    val directory = breakpoint.fileUrl.substringBeforeLast('/').substringAfterLast('/')
    textRenderer.append(fileName)
    textRenderer.append("  $directory", SimpleTextAttributes.GRAYED_ATTRIBUTES)
    textRenderer.append("  ${breakpoint.line + 1}", SimpleTextAttributes.GRAYED_SMALL_ATTRIBUTES)
  }
}
