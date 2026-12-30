package dev.cobalt.vscode.exthost

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.terminal.ui.TerminalWidget
import com.intellij.util.EnvironmentUtil
import com.intellij.util.execution.ParametersListUtil
import com.intellij.util.system.OS
import com.jediterm.terminal.ProcessTtyConnector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.plugins.terminal.LocalTerminalDirectRunner
import org.jetbrains.plugins.terminal.ProxyTtyConnector
import org.jetbrains.plugins.terminal.ShellStartupOptions
import org.jetbrains.plugins.terminal.TerminalTabState
import org.jetbrains.plugins.terminal.TerminalToolWindowManager
import java.nio.file.Path

private const val TERMINALS = "ExtHostTerminalService"
private const val CLOSED_BY_USER = 3

/** The terminals that an extension opens in the terminal window of the IDE. */
internal class HostTerminals(private val project: Project, private val notifier: HostNotifier) : CallGroup {
  private class Terminal(val number: Int, val widget: TerminalWidget)

  /** Only the EDT uses it. The extension names a terminal by its text ID first and by its number later. */
  private val terminals = HashMap<String, Terminal>()
  private val lifetime: Disposable = Disposer.newDisposable("Terminals of a VS Code extension")
  private var lastNumber = 0

  /** Extensions read the default shell from here. */
  fun sendDefaultShell() {
    val shell = EnvironmentUtil.getValue(if (OS.CURRENT == OS.Windows) "ComSpec" else "SHELL") ?: return
    val profile = JsonObject().apply {
      addProperty("profileName", Path.of(shell).fileName.toString())
      addProperty("path", shell)
      addProperty("isDefault", true)
    }
    notifier.notify(TERMINALS, "\$acceptDefaultProfile", profile, profile)
  }

  override suspend fun handle(call: HostCall): RpcValue? {
    if (!call.name.startsWith("MainThreadTerminalService.")) return null
    return withContext(Dispatchers.EDT) {
      when (call.method) {
        "\$createTerminal" -> create(call.text(0), call.objectAt(1))
        "\$sendText" -> find(call)?.let { terminal ->
          if (call.flag(2)) terminal.widget.sendCommandToExecute(call.text(1))
          else terminal.widget.ttyConnectorAccessor.executeWithTtyConnector { it.write(call.text(1)) }
        }
        "\$show" -> find(call)?.let { show(it, !call.flag(1)) }
        "\$hide" -> if (find(call) != null) TerminalToolWindowManager.getInstance(project).toolWindow?.hide()
        "\$dispose" -> find(call)?.let { terminal ->
          TerminalToolWindowManager.getInstance(project).getContainer(terminal.widget)?.content?.let { it.manager?.removeContent(it, true) }
        }
        "\$registerProcessSupport", "\$startSendingCommandEvents", "\$stopSendingCommandEvents", "\$startSendingDataEvents", "\$stopSendingDataEvents",
        "\$setEnvironmentVariableCollection", "\$startLinkProvider", "\$stopLinkProvider" -> Unit
        else -> return@withContext null
      }
      RpcValue.Undefined
    }
  }

  private fun find(call: HostCall): Terminal? = terminals[call.text(0)]

  private fun create(id: String, config: JsonObject) {
    if (config.get("isExtensionCustomPtyTerminal")?.asBoolean == true) throw ExtensionHostException("Cobalt does not support a terminal without a shell yet")
    val name = config.string("name")
    val environment = config.objectAt("env")?.entrySet().orEmpty().filter { (_, value) -> value.isJsonPrimitive }.associate { (key, value) -> key to value.asString }
    val state = TerminalTabState().apply {
      myTabName = name
      myWorkingDirectory = config.get("cwd")?.let(::folder) ?: project.basePath
      myShellCommand = config.string("shellPath")?.let { listOf(it) + shellArguments(config.get("shellArgs")) }
    }
    val widget = TerminalToolWindowManager.getInstance(project).createNewSession(ExtensionTerminalRunner(project, environment), state, null)
    val terminal = Terminal(++lastNumber, widget)
    terminals[id] = terminal
    terminals[terminal.number.toString()] = terminal
    Disposer.register(widget) { closed(id, terminal) }
    notifier.notify(TERMINALS, "\$acceptTerminalOpened", JsonPrimitive(terminal.number), JsonPrimitive(id), JsonPrimitive(name ?: id), config)
    notifier.notify(TERMINALS, "\$acceptActiveTerminalChanged", JsonPrimitive(terminal.number))
    widget.ttyConnectorAccessor.executeWithTtyConnector { connector ->
      val process = generateSequence(connector) { (it as? ProxyTtyConnector)?.connector }.firstNotNullOfOrNull { (it as? ProcessTtyConnector)?.process }
        ?: return@executeWithTtyConnector
      notifier.notify(TERMINALS, "\$acceptTerminalProcessId", JsonPrimitive(terminal.number), JsonPrimitive(process.pid()))
    }
    config.string("initialText")?.let(widget::sendCommandToExecute)
  }

  private fun closed(id: String, terminal: Terminal) {
    terminals.remove(id)
    terminals.remove(terminal.number.toString())
    if (!Disposer.isDisposed(lifetime)) {
      notifier.notify(TERMINALS, "\$acceptTerminalClosed", JsonPrimitive(terminal.number), JsonPrimitive(0), JsonPrimitive(CLOSED_BY_USER))
    }
  }

  private fun show(terminal: Terminal, takesFocus: Boolean) {
    val manager = TerminalToolWindowManager.getInstance(project)
    manager.getContainer(terminal.widget)?.content?.let { it.manager?.setSelectedContent(it, takesFocus) }
    if (takesFocus) manager.toolWindow?.activate(null) else manager.toolWindow?.show()
    notifier.notify(TERMINALS, "\$acceptActiveTerminalChanged", JsonPrimitive(terminal.number))
  }

  private fun folder(value: JsonElement): String? = if (value is JsonObject) pathOf(value).toString() else value.asString

  private fun shellArguments(value: JsonElement?): List<String> = when (value) {
    is JsonArray -> value.map(JsonElement::getAsString)
    is JsonPrimitive -> ParametersListUtil.parse(value.asString)
    else -> emptyList()
  }

  /** The terminals stay open, because the user can still work in them. */
  fun close() = Disposer.dispose(lifetime)
}

/** The variables of the extension win over the ones of the IDE. */
private class ExtensionTerminalRunner(project: Project, private val variables: Map<String, String>) : LocalTerminalDirectRunner(project) {
  override fun configureStartupOptions(baseOptions: ShellStartupOptions): ShellStartupOptions {
    val options = super.configureStartupOptions(baseOptions)
    return options.builder().envVariables(options.envVariables + variables).build()
  }
}
