package dev.cobalt.debug

import com.intellij.icons.AllIcons
import com.intellij.openapi.editor.Document
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.ColoredTextContainer
import com.intellij.ui.SimpleTextAttributes
import com.intellij.xdebugger.XDebuggerUtil
import com.intellij.xdebugger.XExpression
import com.intellij.xdebugger.XSourcePosition
import com.intellij.xdebugger.evaluation.XDebuggerEvaluator
import com.intellij.xdebugger.evaluation.XDebuggerEvaluator.XEvaluationCallback
import com.intellij.xdebugger.frame.XCompositeNode
import com.intellij.xdebugger.frame.XExecutionStack
import com.intellij.xdebugger.frame.XExecutionStack.XStackFrameContainer
import com.intellij.xdebugger.frame.XNamedValue
import com.intellij.xdebugger.frame.XStackFrame
import com.intellij.xdebugger.frame.XSuspendContext
import com.intellij.xdebugger.frame.XSuspendContext.XExecutionStackContainer
import com.intellij.xdebugger.frame.XValueChildrenList
import com.intellij.xdebugger.frame.XValueGroup
import com.intellij.xdebugger.frame.XValueModifier
import com.intellij.xdebugger.frame.XValueModifier.XModificationCallback
import com.intellij.xdebugger.frame.XValueNode
import com.intellij.xdebugger.frame.XValuePlace
import com.intellij.xdebugger.frame.presentation.XRegularValuePresentation
import org.eclipse.lsp4j.debug.Scope
import org.eclipse.lsp4j.debug.StackFrame

internal class DapSuspendContext(
  private val active: DapExecutionStack,
  private val stacks: List<DapExecutionStack>,
) : XSuspendContext() {
  val activeThreadId: Int
    get() = active.threadId

  override fun getActiveExecutionStack(): XExecutionStack = active

  override fun getExecutionStacks(): Array<XExecutionStack> = stacks.toTypedArray<XExecutionStack>()

  override fun computeExecutionStacks(container: XExecutionStackContainer) {
    container.addExecutionStack(stacks, true)
  }
}

/** One page of frames from `stackTrace`. [complete] is true when no deeper frame exists. */
internal class DapFramePage(val frames: List<DapStackFrame>, val complete: Boolean)

/**
 * One thread. The stopped thread gets its first page of frames before the session shows the stop.
 * Another thread loads its frames when the user selects it. Deeper pages go to the same container until the stack is complete.
 */
internal class DapExecutionStack(
  private val process: DapDebugProcess,
  val threadId: Int,
  name: String,
  private val firstPage: DapFramePage?,
) : XExecutionStack(name) {
  override fun getTopFrame(): XStackFrame? = firstPage?.frames?.firstOrNull()

  override fun computeStackFrames(firstFrameIndex: Int, container: XStackFrameContainer) {
    val page = firstPage
    if (page == null) {
      loadFrom(firstFrameIndex, container)
      return
    }
    container.addStackFrames(page.frames.drop(firstFrameIndex), page.complete)
    if (!page.complete) {
      loadFrom(maxOf(firstFrameIndex, page.frames.size), container)
    }
  }

  private fun loadFrom(startFrame: Int, container: XStackFrameContainer) {
    if (container.isObsolete) return
    process.loadFrames(threadId, startFrame).whenComplete { result, error ->
      if (error != null) {
        container.errorOccurred(errorMessage(error))
        return@whenComplete
      }
      container.addStackFrames(result.frames, result.complete)
      if (!result.complete) {
        loadFrom(startFrame + result.frames.size, container)
      }
    }
  }
}

internal class DapStackFrame(private val process: DapDebugProcess, private val frame: StackFrame) : XStackFrame() {
  private val position: XSourcePosition? = run {
    val path = frame.source?.path ?: return@run null
    if (frame.line <= 0) return@run null
    val file = LocalFileSystem.getInstance().findFileByPath(FileUtil.toSystemIndependentName(path)) ?: return@run null
    XDebuggerUtil.getInstance().createPosition(file, frame.line - 1)
  }
  private val evaluator = DapEvaluator(process, frame.id)

  override fun getSourcePosition(): XSourcePosition? = position

  override fun getEvaluator(): XDebuggerEvaluator = evaluator

  override fun customizePresentation(component: ColoredTextContainer) {
    component.append(frame.name ?: CobaltDebugBundle.message("frame.unknown"), SimpleTextAttributes.REGULAR_ATTRIBUTES)
    val source = frame.source
    val fileName = source?.name ?: source?.path?.let { FileUtil.toSystemIndependentName(it).substringAfterLast('/') }
    if (fileName != null && frame.line > 0) {
      component.append(" $fileName:${frame.line}", SimpleTextAttributes.GRAYED_ATTRIBUTES)
    }
    component.setIcon(AllIcons.Debugger.Frame)
  }

  override fun computeChildren(node: XCompositeNode) {
    process.loadScopes(frame.id, node)
  }
}

/** A scope after the first one, such as globals or registers. It loads its variables when the user opens it. */
internal class DapScopeGroup(private val process: DapDebugProcess, private val scope: Scope) : XValueGroup(scope.name.orEmpty()) {
  override fun isAutoExpand(): Boolean = false

  override fun computeChildren(node: XCompositeNode) {
    process.loadChildren(scope.variablesReference, scope.indexedVariables, node)
  }
}

/**
 * A DAP variable or the result of an evaluation.
 *
 * [containerReference] is the reference of the parent. `setVariable` needs it, so an evaluation result has none.
 * [indexedVariables] is the number of indexed children, if the adapter gives it. Then the children load in pages.
 */
internal class DapValue(
  private val process: DapDebugProcess,
  name: String,
  private val value: String,
  private val type: String?,
  private val variablesReference: Int,
  private val indexedVariables: Int?,
  private val evaluateName: String?,
  private val containerReference: Int?,
) : XNamedValue(name) {
  override fun computePresentation(node: XValueNode, place: XValuePlace) {
    node.setPresentation(AllIcons.Nodes.Variable, XRegularValuePresentation(value, type?.takeIf { it.isNotBlank() }), variablesReference > 0)
  }

  override fun computeChildren(node: XCompositeNode) {
    if (variablesReference > 0) {
      process.loadChildren(variablesReference, indexedVariables, node)
    }
    else {
      node.addChildren(XValueChildrenList(), true)
    }
  }

  override fun getEvaluationExpression(): String? = evaluateName

  override fun getModifier(): XValueModifier? {
    val container = containerReference ?: return null
    if (process.capabilities.supportsSetVariable != true) {
      return null
    }
    return object : XValueModifier() {
      override fun setValue(expression: XExpression, callback: XModificationCallback) {
        process.setVariable(container, name, expression.expression, callback)
      }

      override fun getInitialValueEditorText(): String = value
    }
  }
}

internal class DapEvaluator(private val process: DapDebugProcess, private val frameId: Int?) : XDebuggerEvaluator() {
  override fun evaluate(expression: String, callback: XEvaluationCallback, expressionPosition: XSourcePosition?) {
    process.evaluate(expression, frameId, callback)
  }

  /** Finds a name with its members, such as `user.address.city`, so hover works without a language parser. */
  override fun getExpressionRangeAtOffset(project: Project, document: Document, offset: Int, sideEffectsAllowed: Boolean): TextRange? {
    val text = document.charsSequence
    if (offset < 0 || offset >= text.length || !isNamePart(text[offset])) {
      return null
    }
    var end = offset
    while (end < text.length && isNamePart(text[end])) {
      end++
    }
    var start = offset
    while (start > 0 && (isNamePart(text[start - 1]) || text[start - 1] == '.')) {
      start--
    }
    while (start < end && !Character.isJavaIdentifierStart(text[start])) {
      start++
    }
    return if (start < end) TextRange(start, end) else null
  }

  private fun isNamePart(char: Char): Boolean = Character.isJavaIdentifierPart(char)
}
