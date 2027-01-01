package dev.cobalt.debug

import com.intellij.codeInsight.completion.CompletionParameters
import com.intellij.codeInsight.lookup.LookupManager
import com.intellij.execution.filters.TextConsoleBuilderFactory
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.ui.ConsoleView
import com.intellij.execution.ui.ConsoleViewContentType
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CustomShortcutSet
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.ui.TextFieldWithAutoCompletion
import com.intellij.util.ui.JBUI
import java.awt.BorderLayout
import java.awt.event.KeyEvent
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.KeyStroke

private const val COMPLETION_TIMEOUT_MILLIS = 2000L
private const val COMPLETION_POLL_MILLIS = 50L
private const val MAX_HISTORY = 100

/**
 * The debug console of a session, as in VS Code. It shows the output of the program and of the adapter.
 * The input line at the bottom evaluates an expression in the current frame. The adapter completes names.
 * Up and Down go through the earlier expressions.
 * It is a [ConsoleView], because the debugger casts the console of a session to [ConsoleView].
 */
internal class DapConsole private constructor(
  project: Project,
  private val process: DapDebugProcess,
  handler: ProcessHandler,
  private val console: ConsoleView,
) : ConsoleView by console {
  constructor(project: Project, process: DapDebugProcess, handler: ProcessHandler) :
    this(project, process, handler, TextConsoleBuilderFactory.getInstance().createBuilder(project).console)

  private val input = TextFieldWithAutoCompletion(project, CompletionProvider(process), false, null)
  private val panel = JPanel(BorderLayout())
  private val history = ArrayDeque<String>()
  private var historyIndex = 0

  init {
    console.attachToProcess(handler)
    input.setPlaceholder(CobaltDebugBundle.message("console.input.placeholder"))
    input.setShowPlaceholderWhenFocused(true)
    input.border = JBUI.Borders.customLineTop(JBUI.CurrentTheme.ToolWindow.borderColor())
    panel.add(console.component, BorderLayout.CENTER)
    panel.add(input, BorderLayout.SOUTH)
    registerKey(KeyEvent.VK_ENTER) { submit() }
    registerKey(KeyEvent.VK_UP) { showHistory(-1) }
    registerKey(KeyEvent.VK_DOWN) { showHistory(1) }
  }

  override fun getComponent(): JComponent = panel

  override fun getPreferredFocusableComponent(): JComponent = input

  /** Disposes the inner console. The key actions of the input line are children of this console in the [Disposer] tree. */
  override fun dispose() {
    console.dispose()
  }

  /** A key of the input line. An open completion list keeps the key for itself. */
  private fun registerKey(keyCode: Int, action: () -> Unit) {
    object : DumbAwareAction() {
      override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT

      override fun update(event: AnActionEvent) {
        event.presentation.isEnabled = input.editor?.let { LookupManager.getActiveLookup(it) } == null
      }

      override fun actionPerformed(event: AnActionEvent) = action()
    }.registerCustomShortcutSet(CustomShortcutSet(KeyStroke.getKeyStroke(keyCode, 0)), input, this)
  }

  private fun submit() {
    val expression = input.text.trim()
    if (expression.isEmpty()) return
    history.remove(expression)
    history.addLast(expression)
    if (history.size > MAX_HISTORY) history.removeFirst()
    historyIndex = history.size
    input.text = ""
    console.print("> $expression\n", ConsoleViewContentType.USER_INPUT)
    process.evaluateInConsole(expression).whenComplete { response, error ->
      when {
        error != null -> console.print(errorMessage(error) + "\n", ConsoleViewContentType.ERROR_OUTPUT)
        response == null -> console.print(CobaltDebugBundle.message("evaluate.no.result") + "\n", ConsoleViewContentType.ERROR_OUTPUT)
        else -> console.print(response.result.orEmpty() + "\n", ConsoleViewContentType.NORMAL_OUTPUT)
      }
    }
  }

  private fun showHistory(step: Int) {
    if (history.isEmpty()) return
    historyIndex = (historyIndex + step).coerceIn(0, history.size)
    input.text = history.getOrNull(historyIndex).orEmpty()
  }
}

/** Asks the adapter for completions of the whole input line at the caret. */
private class CompletionProvider(private val process: DapDebugProcess) : TextFieldWithAutoCompletion.StringsCompletionProvider(null, null) {
  override fun getItems(prefix: String?, cached: Boolean, parameters: CompletionParameters?): Collection<String> {
    if (parameters == null) return emptyList()
    val future = process.completions(parameters.editor.document.text, parameters.offset)
    return await(future).orEmpty()
  }

  /** Waits for the adapter, and stops when the user closes the completion list. */
  private fun <T> await(future: CompletableFuture<T>): T? {
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(COMPLETION_TIMEOUT_MILLIS)
    while (System.nanoTime() < deadline) {
      ProgressManager.checkCanceled()
      try {
        return future.get(COMPLETION_POLL_MILLIS, TimeUnit.MILLISECONDS)
      }
      catch (_: TimeoutException) {
      }
      catch (_: Exception) {
        return null
      }
    }
    future.cancel(false)
    return null
  }
}
