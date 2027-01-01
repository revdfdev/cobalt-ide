package dev.cobalt.run

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.PtyCommandLine
import com.intellij.execution.process.KillableProcessHandler
import com.intellij.execution.process.NopProcessHandler
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessTerminatedListener
import com.intellij.execution.ui.ConsoleViewContentType
import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.terminal.TerminalExecutionConsole
import com.intellij.terminal.TerminalExecutionConsoleBuilder
import com.intellij.ui.content.Content
import com.intellij.ui.content.ContentFactory
import com.intellij.util.concurrency.annotations.RequiresEdt
import com.intellij.util.execution.ParametersListUtil
import com.intellij.util.io.BaseOutputReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.BorderLayout
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import javax.swing.JPanel

internal const val TOOL_WINDOW_ID = "Cobalt Run"
private const val TERMINAL_COLUMNS = 120

/** One command as the user runs it: the target, the extra arguments and the environment from the Run panel. */
internal data class RunRequest(
  val target: RunTarget,
  val extraArgs: List<String>,
  val environment: Map<String, String>,
  val passParentEnvironment: Boolean,
) {
  val command: List<String> get() = listOf(target.action.binary) + target.action.args + extraArgs
  val title: String get() = if (target.directory == target.displayDirectory) target.action.label else "${target.action.label} · ${target.displayDirectory}"
}

/** Runs each [RunRequest] in a tab of the Cobalt Run tool window. A second run of the same request uses the same tab. */
@Service(Service.Level.PROJECT)
internal class CobaltRunner(private val project: Project) {
  private val sessions = LinkedHashMap<RunRequest, RunSession>()

  @RequiresEdt
  fun run(request: RunRequest) {
    val toolWindow = ToolWindowManager.getInstance(project).getToolWindow(TOOL_WINDOW_ID) ?: return
    val session = sessions[request]?.takeIf { !it.isClosed } ?: RunSession(project, request) { sessions.remove(request) }.also { session ->
      sessions[request] = session
      toolWindow.contentManager.addContent(session.content)
    }
    toolWindow.contentManager.setSelectedContent(session.content)
    toolWindow.activate(null, false)
    session.start()
  }
}

/** A tab with a terminal view, and Rerun and Stop buttons. Each start makes a new terminal view, so the output of a run starts empty. */
private class RunSession(private val project: Project, private val request: RunRequest, onClose: () -> Unit) {
  private val panel = JPanel(BorderLayout())
  private var console: TerminalExecutionConsole? = null
  private var processHandler: ProcessHandler? = null
  var isClosed: Boolean = false
    private set

  val content: Content = ContentFactory.getInstance().createContent(panel, request.title, false).apply {
    isCloseable = true
    setDisposer {
      isClosed = true
      onClose()
      processHandler?.destroyProcess()
      console?.let(Disposer::dispose)
      console = null
    }
  }

  init {
    val actions = DefaultActionGroup(RerunAction(), StopAction())
    val toolbar = ActionManager.getInstance().createActionToolbar("CobaltRun", actions, false)
    toolbar.targetComponent = panel
    panel.add(toolbar.component, BorderLayout.WEST)
  }

  val isRunning: Boolean get() = processHandler?.let { !it.isProcessTerminated } == true

  @RequiresEdt
  fun start() {
    processHandler?.destroyProcess()
    console?.let { old ->
      panel.remove(old.component)
      Disposer.dispose(old)
    }
    val newConsole = TerminalExecutionConsoleBuilder(project).build()
    console = newConsole
    panel.add(newConsole.component, BorderLayout.CENTER)
    panel.revalidate()
    panel.repaint()

    val binary = request.target.action.binary
    val binaryPath = CobaltProjectDetector.findBinary(binary)
    if (binaryPath == null) {
      showError(newConsole, CobaltRunBundle.message("run.error.tool.missing", binary, request.target.action.installHint))
      return
    }
    newConsole.print("> ${ParametersListUtil.join(request.command)}\n", ConsoleViewContentType.SYSTEM_OUTPUT)
    project.service<CobaltRunScope>().scope.launch {
      val handler = try {
        withContext(Dispatchers.IO) { createProcessHandler(binaryPath) }
      }
      catch (e: ExecutionException) {
        withContext(Dispatchers.EDT) {
          if (console === newConsole) {
            showError(newConsole, CobaltRunBundle.message("run.error.start", e.message ?: e.javaClass.simpleName))
          }
        }
        return@launch
      }
      withContext(Dispatchers.EDT) {
        // The user closed the tab or started the run again while the process started.
        if (isClosed || console !== newConsole) {
          handler.destroyProcess()
          return@withContext
        }
        processHandler = handler
        newConsole.attachToProcess(handler)
        handler.startNotify()
      }
    }
  }

  /** The terminal view shows text only after it attaches to a process. So an error with no process attaches a process that ends at once. */
  @RequiresEdt
  private fun showError(console: TerminalExecutionConsole, message: String) {
    val handler = NopProcessHandler()
    console.attachToProcess(handler)
    console.print(message + "\n", ConsoleViewContentType.ERROR_OUTPUT)
    handler.startNotify()
    handler.destroyProcess()
  }

  @RequiresEdt
  fun stop() {
    processHandler?.destroyProcess()
  }

  private fun createProcessHandler(binaryPath: String): ProcessHandler {
    val commandLine = PtyCommandLine()
      .withConsoleMode(false)
      .withInitialColumns(TERMINAL_COLUMNS)
      .withExePath(binaryPath)
      .withParameters(request.command.drop(1))
      .withWorkingDirectory(Path.of(request.target.directory))
      .withCharset(StandardCharsets.UTF_8)
      .withEnvironment(request.environment)
      .withParentEnvironmentType(
        if (request.passParentEnvironment) GeneralCommandLine.ParentEnvironmentType.CONSOLE
        else GeneralCommandLine.ParentEnvironmentType.NONE
      )
    val handler = object : KillableProcessHandler(commandLine) {
      override fun readerOptions(): BaseOutputReader.Options = BaseOutputReader.Options.forTerminalPtyProcess()
    }
    ProcessTerminatedListener.attach(handler)
    return handler
  }

  private inner class RerunAction : DumbAwareAction(CobaltRunBundle.message("run.action.rerun"), null, AllIcons.Actions.Restart) {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT

    override fun actionPerformed(e: AnActionEvent) = start()
  }

  private inner class StopAction : DumbAwareAction(CobaltRunBundle.message("run.action.stop"), null, AllIcons.Actions.Suspend) {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT

    override fun update(e: AnActionEvent) {
      e.presentation.isEnabled = isRunning
    }

    override fun actionPerformed(e: AnActionEvent) = stop()
  }
}
