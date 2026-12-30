package dev.cobalt.debug

import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.fileTypes.PlainTextFileType
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.editor.Document
import com.intellij.testFramework.LightVirtualFile
import com.intellij.xdebugger.XExpression
import com.intellij.xdebugger.XSourcePosition
import com.intellij.xdebugger.breakpoints.XBreakpointProperties
import com.intellij.xdebugger.breakpoints.XLineBreakpoint
import com.intellij.xdebugger.breakpoints.XLineBreakpointType
import com.intellij.xdebugger.evaluation.EvaluationMode
import com.intellij.xdebugger.evaluation.XDebuggerEditorsProvider

/** A line breakpoint has no own properties. Condition and log expression belong to every breakpoint. */
class DapBreakpointProperties : XBreakpointProperties<DapBreakpointProperties>() {
  override fun getState(): DapBreakpointProperties = this

  override fun loadState(state: DapBreakpointProperties) {
  }
}

/** The line breakpoint of the languages that Cobalt debugs through DAP. */
class DapLineBreakpointType : XLineBreakpointType<DapBreakpointProperties>(ID, CobaltDebugBundle.message("breakpoint.type.title")) {
  override fun canPutAt(file: VirtualFile, line: Int, project: Project): Boolean =
    file.extension?.lowercase() in SOURCE_EXTENSIONS

  override fun createBreakpointProperties(file: VirtualFile, line: Int): DapBreakpointProperties = DapBreakpointProperties()

  override fun getEditorsProvider(breakpoint: XLineBreakpoint<DapBreakpointProperties>, project: Project): XDebuggerEditorsProvider =
    DapEditorsProvider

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
