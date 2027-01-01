package dev.cobalt.debug

import com.intellij.icons.AllIcons
import com.intellij.openapi.application.ReadAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.util.io.FileUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.ColoredTextContainer
import com.intellij.ui.SimpleTextAttributes
import com.intellij.util.ThreeState
import com.intellij.xdebugger.XDebuggerUtil
import com.intellij.xdebugger.XExpression
import com.intellij.xdebugger.XSourcePosition
import com.intellij.xdebugger.evaluation.XDebuggerEvaluator
import com.intellij.xdebugger.evaluation.XDebuggerEvaluator.XEvaluationCallback
import com.intellij.xdebugger.frame.XCompositeNode
import com.intellij.xdebugger.frame.XExecutionStack
import com.intellij.xdebugger.frame.XExecutionStack.XStackFrameContainer
import com.intellij.xdebugger.frame.XInlineDebuggerDataCallback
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
  private val inlineLines: Map<String, List<Int>> by lazy { position?.let(::namesByLine).orEmpty() }

  val frameId: Int
    get() = frame.id

  override fun getSourcePosition(): XSourcePosition? = position

  /**
   * The source positions where the inline value of the local [name] goes, or none outside the file of the frame.
   * The values go at the lines from the start of the function to the stop line, as the default of VS Code does.
   */
  fun inlinePositions(name: String): List<XSourcePosition> {
    val file = position?.file ?: return emptyList()
    return inlineLines[name].orEmpty().mapNotNull { XDebuggerUtil.getInstance().createPosition(file, it) }
  }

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
    process.loadScopes(this, node)
  }
}

private const val MAX_INLINE_LINES = 100
private val NAME = Regex("[A-Za-z_$][A-Za-z0-9_$]*")

private val FUNCTION_KEYWORD = Regex("""^\s*(?:(?:pub(?:\([^)]*\))?|async|unsafe|const|static|export|default|public|private|protected|override)\s+)*(?:fn|func|function|def)\b""")
private val CONTROL_KEYWORD = Regex("""^\s*(?:\}\s*)?(?:if|else|for|while|switch|match|catch|try|do|loop|with|return)\b""")

/**
 * Maps each name to the 0-based lines where it appears, from the start of the function to the stop line.
 * Without a language parser, the start of the function is the nearest line above that [isFunctionStart] accepts.
 * The search stops after [MAX_INLINE_LINES] lines. Text after `//` is a comment and does not count.
 */
private fun namesByLine(position: XSourcePosition): Map<String, List<Int>> {
  val text = ReadAction.compute<CharSequence?, RuntimeException> {
    FileDocumentManager.getInstance().getDocument(position.file)?.immutableCharSequence
  } ?: return emptyMap()
  val lines = text.lines()
  val stopLine = position.line
  if (stopLine !in lines.indices) return emptyMap()
  val stopIndent = indentOf(lines[stopLine])
  var startLine = stopLine
  while (startLine > 0 && stopLine - startLine < MAX_INLINE_LINES && !isFunctionStart(lines[startLine], stopIndent)) {
    startLine--
  }
  val result = LinkedHashMap<String, MutableList<Int>>()
  for (line in startLine..stopLine) {
    val code = lines[line].substringBefore("//")
    for (match in NAME.findAll(code).map { it.value }.distinct()) {
      result.getOrPut(match) { mutableListOf() }.add(line)
    }
  }
  return result
}

/**
 * A line that starts a function: a function keyword (`fn`, `func`, `function`, `def`), a line at column 0 with a "(",
 * or a line with less indent than the stop line that has a "(", ends with "{" and is not a control statement.
 * The last form finds a method of a JavaScript class or a C++ class.
 */
private fun isFunctionStart(line: String, stopIndent: Int): Boolean {
  if (line.isBlank()) return false
  if (FUNCTION_KEYWORD.containsMatchIn(line)) return true
  val first = line[0]
  if (!first.isWhitespace()) return first != '}' && first != '#' && first != '/' && first != '*' && '(' in line
  val code = line.substringBefore("//").trimEnd()
  return indentOf(line) < stopIndent && '(' in code && code.endsWith("{") && !CONTROL_KEYWORD.containsMatchIn(code)
}

private fun indentOf(line: String): Int = line.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) line.length else it }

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
  private val frame: DapStackFrame? = null,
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

  /** A local of the frame shows its value at the end of each line where it appears. Other values show none. */
  override fun computeInlineDebuggerData(callback: XInlineDebuggerDataCallback): ThreeState {
    val frame = frame ?: return ThreeState.NO
    val positions = frame.inlinePositions(name)
    if (positions.isEmpty()) return ThreeState.NO
    positions.forEach(callback::computed)
    return ThreeState.YES
  }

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
