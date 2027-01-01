package dev.cobalt.debug

import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.fileTypes.PlainTextFileType
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.editor.Document
import com.intellij.testFramework.LightVirtualFile
import com.intellij.icons.AllIcons
import com.intellij.openapi.ui.Messages
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.concurrency.annotations.RequiresEdt
import com.intellij.util.xmlb.annotations.Attribute
import com.intellij.xdebugger.XDebuggerManager
import com.intellij.xdebugger.XExpression
import com.intellij.xdebugger.XSourcePosition
import com.intellij.xdebugger.breakpoints.XBreakpoint
import com.intellij.xdebugger.breakpoints.XBreakpointProperties
import com.intellij.xdebugger.breakpoints.XBreakpointType
import com.intellij.xdebugger.breakpoints.XLineBreakpoint
import com.intellij.xdebugger.breakpoints.XLineBreakpointType
import com.intellij.xdebugger.evaluation.EvaluationMode
import com.intellij.xdebugger.breakpoints.ui.XBreakpointCustomPropertiesPanel
import com.intellij.xdebugger.evaluation.XDebuggerEditorsProvider
import com.intellij.xdebugger.impl.breakpoints.XBreakpointBase
import java.util.EnumSet
import javax.swing.Icon
import javax.swing.JComponent

/**
 * The properties of a line breakpoint. Condition and log expression belong to every breakpoint.
 * [hitCondition] is the DAP hit count, such as `5` or `>= 5`. The adapter parses it.
 */
class DapBreakpointProperties : XBreakpointProperties<DapBreakpointProperties>() {
  @get:Attribute("hitCondition")
  var hitCondition: String? = null

  override fun getState(): DapBreakpointProperties = this

  override fun loadState(state: DapBreakpointProperties) {
    hitCondition = state.hitCondition
  }
}

/** The line breakpoint of the languages that Cobalt debugs through DAP. */
class DapLineBreakpointType : XLineBreakpointType<DapBreakpointProperties>(ID, CobaltDebugBundle.message("breakpoint.type.title")) {
  override fun canPutAt(file: VirtualFile, line: Int, project: Project): Boolean =
    file.extension?.lowercase() in SOURCE_EXTENSIONS

  override fun createBreakpointProperties(file: VirtualFile, line: Int): DapBreakpointProperties = DapBreakpointProperties()

  override fun getEditorsProvider(breakpoint: XLineBreakpoint<DapBreakpointProperties>, project: Project): XDebuggerEditorsProvider =
    DapEditorsProvider

  override fun createCustomPropertiesPanel(project: Project): XBreakpointCustomPropertiesPanel<XLineBreakpoint<DapBreakpointProperties>> =
    HitCountPanel()

  override fun getPropertyXMLDescriptions(breakpoint: XLineBreakpoint<DapBreakpointProperties>): List<String> {
    val hitCondition = breakpoint.properties?.hitCondition?.takeIf { it.isNotBlank() } ?: return super.getPropertyXMLDescriptions(breakpoint)
    return super.getPropertyXMLDescriptions(breakpoint) + CobaltDebugBundle.message("breakpoint.hit.count.description", hitCondition)
  }

  companion object {
    const val ID: String = "cobalt-dap-line"

    private val SOURCE_EXTENSIONS: Set<String> = setOf(
      "go",
      "rs",
      "c", "h", "cc", "cpp", "cxx", "c++", "hh", "hpp", "hxx", "h++", "m", "mm",
      "js", "mjs", "cjs", "jsx", "ts", "mts", "cts", "tsx", "vue", "svelte",
    )
  }
}

/** The hit count field of the breakpoint dialog. An empty field means that every hit stops. */
private class HitCountPanel : XBreakpointCustomPropertiesPanel<XLineBreakpoint<DapBreakpointProperties>>() {
  private val field = JBTextField(10)
  private val component = panel {
    row(CobaltDebugBundle.message("breakpoint.hit.count")) {
      cell(field).comment(CobaltDebugBundle.message("breakpoint.hit.count.comment"))
    }
  }

  override fun getComponent(): JComponent = component

  override fun saveTo(breakpoint: XLineBreakpoint<DapBreakpointProperties>) {
    val properties = breakpoint.properties ?: return
    val value = field.text.trim().ifEmpty { null }
    if (properties.hitCondition != value) {
      properties.hitCondition = value
      (breakpoint as? XBreakpointBase<*, *, *>)?.fireBreakpointChanged()
    }
  }

  override fun loadFrom(breakpoint: XLineBreakpoint<DapBreakpointProperties>) {
    field.text = breakpoint.properties?.hitCondition.orEmpty()
  }
}

/**
 * One exception filter of a debug adapter, such as "Uncaught Exceptions" of js-debug or "Rust Panics" of lldb-dap.
 * The session adds one breakpoint for each filter that the adapter reports, enabled as the adapter's default.
 * The user turns a filter on or off with the check box of the breakpoint.
 */
class DapExceptionBreakpointProperties : XBreakpointProperties<DapExceptionBreakpointProperties>() {
  @get:Attribute("adapter")
  var adapter: String = ""

  @get:Attribute("filter")
  var filter: String = ""

  @get:Attribute("label")
  var label: String = ""

  override fun getState(): DapExceptionBreakpointProperties = this

  override fun loadState(state: DapExceptionBreakpointProperties) {
    adapter = state.adapter
    filter = state.filter
    label = state.label
  }
}

class DapExceptionBreakpointType : XBreakpointType<XBreakpoint<DapExceptionBreakpointProperties>, DapExceptionBreakpointProperties>(
  ID, CobaltDebugBundle.message("breakpoint.exception.type.title"),
) {
  override fun getDisplayText(breakpoint: XBreakpoint<DapExceptionBreakpointProperties>): String {
    val properties = breakpoint.properties
    val adapter = DebugAdapterKind.entries.firstOrNull { it.name == properties.adapter }?.displayName ?: properties.adapter
    return CobaltDebugBundle.message("breakpoint.exception.text", properties.label, adapter)
  }

  override fun getEnabledIcon(): Icon = AllIcons.Debugger.Db_exception_breakpoint

  override fun getDisabledIcon(): Icon = AllIcons.Debugger.Db_disabled_exception_breakpoint

  override fun createProperties(): DapExceptionBreakpointProperties = DapExceptionBreakpointProperties()

  override fun getVisibleStandardPanels(): EnumSet<StandardPanels> = EnumSet.noneOf(StandardPanels::class.java)

  companion object {
    const val ID: String = "cobalt-dap-exception"
  }
}

/** A breakpoint on a function name. The adapter finds the function, as the "+" of the VS Code Breakpoints view does. */
class DapFunctionBreakpointProperties : XBreakpointProperties<DapFunctionBreakpointProperties>() {
  @get:Attribute("function")
  var function: String = ""

  override fun getState(): DapFunctionBreakpointProperties = this

  override fun loadState(state: DapFunctionBreakpointProperties) {
    function = state.function
  }
}

class DapFunctionBreakpointType : XBreakpointType<XBreakpoint<DapFunctionBreakpointProperties>, DapFunctionBreakpointProperties>(
  ID, CobaltDebugBundle.message("breakpoint.function.type.title"),
) {
  override fun getDisplayText(breakpoint: XBreakpoint<DapFunctionBreakpointProperties>): String =
    CobaltDebugBundle.message("breakpoint.function.text", breakpoint.properties.function)

  override fun getEnabledIcon(): Icon = AllIcons.Debugger.Db_method_breakpoint

  override fun getDisabledIcon(): Icon = AllIcons.Debugger.Db_disabled_method_breakpoint

  override fun createProperties(): DapFunctionBreakpointProperties = DapFunctionBreakpointProperties()

  override fun isAddBreakpointButtonVisible(): Boolean = true

  override fun getEditorsProvider(): XDebuggerEditorsProvider = DapEditorsProvider

  override fun getEditorsProvider(breakpoint: XBreakpoint<DapFunctionBreakpointProperties>, project: Project): XDebuggerEditorsProvider =
    DapEditorsProvider

  @RequiresEdt
  override fun addBreakpoint(project: Project, parentComponent: JComponent?): XBreakpoint<DapFunctionBreakpointProperties>? {
    val function = Messages.showInputDialog(
      project,
      CobaltDebugBundle.message("breakpoint.function.prompt"),
      CobaltDebugBundle.message("breakpoint.function.type.title"),
      null,
    )?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val properties = DapFunctionBreakpointProperties().apply { this.function = function }
    return XDebuggerManager.getInstance(project).breakpointManager.addBreakpoint(this, properties)
  }

  companion object {
    const val ID: String = "cobalt-dap-function"
  }
}

/** Expressions are plain text. The adapter parses them in the language of the program. */
internal object DapEditorsProvider : XDebuggerEditorsProvider() {
  override fun getFileType(): FileType = PlainTextFileType.INSTANCE

  override fun createDocument(project: Project, expression: XExpression, sourcePosition: XSourcePosition?, mode: EvaluationMode, purpose: String?): Document =
    documentFor(expression.expression)

  @Deprecated("Deprecated in Java")
  override fun createDocument(project: Project, text: String, sourcePosition: XSourcePosition?, mode: EvaluationMode): Document =
    documentFor(text)

  private fun documentFor(text: String): Document {
    val file = LightVirtualFile("cobalt-debug-expression.txt", PlainTextFileType.INSTANCE, text)
    return checkNotNull(FileDocumentManager.getInstance().getDocument(file))
  }
}
