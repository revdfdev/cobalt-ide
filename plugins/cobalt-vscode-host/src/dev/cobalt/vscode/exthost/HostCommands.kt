package dev.cobalt.vscode.exthost

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.intellij.ide.actions.RevealFileAction
import com.intellij.ide.impl.ProjectUtil
import com.intellij.ide.projectView.ProjectView
import com.intellij.openapi.application.EDT
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.wm.ToolWindowManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** The parts of the window that an extension can control. The calls come on any thread. */
internal interface HostWindow {
  fun showView(viewId: String, takesFocus: Boolean)
  fun showSideBar()
  fun hideSideBar()
  fun toggleSideBar()
  fun maximizeSideBar()
  fun restartExtension()
}

/** The commands of the extension, and the commands of VS Code that Cobalt has too. */
internal class HostCommands(
  private val project: Project,
  private val extension: ExtensionDescription,
  private val connection: ExtensionHostConnection,
  private val contextKeys: ContextKeys,
  private val window: HostWindow,
  private val activate: suspend (String) -> Unit,
  private val openUri: suspend (JsonObject) -> Boolean,
  private val openSettings: suspend () -> Unit,
) : CallGroup {
  private val registered: MutableSet<String> = ConcurrentHashMap.newKeySet()

  override suspend fun handle(call: HostCall): RpcValue? {
    when (call.name) {
      "MainThreadCommands.\$registerCommand" -> registered.add(call.text(0))
      "MainThreadCommands.\$unregisterCommand" -> registered.remove(call.text(0))
      "MainThreadCommands.\$fireCommandActivationEvent" -> activate("onCommand:${call.text(0)}")
      "MainThreadCommands.\$getCommands" -> return RpcValue.Json(jsonArray((registered + extension.commands.map { it.id }).map(::JsonPrimitive)))
      "MainThreadCommands.\$executeCommand" -> return run(call.text(0), call.list(1))
      else -> return null
    }
    return RpcValue.Undefined
  }

  /** Starts the extension that owns the command first, as VS Code does. */
  suspend fun run(id: String, arguments: List<JsonElement> = emptyList()): RpcValue {
    if (id !in registered && runBuiltIn(id, arguments)) return RpcValue.Undefined
    if (id == "vscode.getEditorLayout") return RpcValue.Json(JsonObject().apply {
      addProperty("orientation", 0)
      add("groups", JsonArray().apply { add(JsonObject()) })
    })
    activate("onCommand:$id")
    if (id !in registered) throw ExtensionHostException("command '$id' not found")
    return connection.call("ExtHostCommands", "\$executeContributedCommand", JsonPrimitive(id), *arguments.toTypedArray())
  }

  /** Returns `false` for a command that Cobalt does not have. */
  private suspend fun runBuiltIn(id: String, arguments: List<JsonElement>): Boolean {
    val views = extension.sideBarViews
    when (id) {
      "_setContext" -> contextKeys.set(arguments.first().asString, arguments.getOrNull(1) ?: JsonNull.INSTANCE)
      "_workbench.open" -> openUri(uri(arguments.firstOrNull()) ?: return false)
      "revealFileInOS" -> withContext(Dispatchers.IO) { RevealFileAction.openFile(pathOf(uri(arguments.firstOrNull()) ?: return@withContext)) }
      "revealInExplorer" -> {
        val path = pathOf(uri(arguments.firstOrNull()) ?: return false)
        val file = withContext(Dispatchers.IO) { LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path) } ?: return true
        withContext(Dispatchers.EDT) { ProjectView.getInstance(project).select(null, file, true) }
      }
      "vscode.openFolder" -> {
        val path = pathOf(uri(arguments.firstOrNull()) ?: return false)
        ProjectUtil.openOrImportAsync(path)
      }
      "workbench.action.openSettings", "workbench.action.openSettingsJson" -> openSettings()
      "workbench.action.reloadWindow" -> window.restartExtension()
      "workbench.action.closeAuxiliaryBar" -> window.hideSideBar()
      "workbench.action.toggleAuxiliaryBar" -> window.toggleSideBar()
      "workbench.action.focusAuxiliaryBar" -> window.showSideBar()
      "workbench.action.maximizeAuxiliaryBar" -> window.maximizeSideBar()
      "workbench.action.terminal.focus" -> withContext(Dispatchers.EDT) { ToolWindowManager.getInstance(project).getToolWindow("Terminal")?.activate(null) }
      "workbench.action.focusActiveEditorGroup", "workbench.action.focusFirstEditorGroup" ->
        withContext(Dispatchers.EDT) { ToolWindowManager.getInstance(project).activateEditorComponent() }
      // An editor tab of Cobalt has no preview state and no lock, so the state that the extension wants is already there.
      "workbench.action.lockEditorGroup", "workbench.action.unlockEditorGroup", "workbench.action.pinEditor", "noop" -> Unit
      else -> {
        val view = views.find { id == "${it.id}.focus" || id == "${it.id}.open" || id == "workbench.view.extension.${it.containerId}" } ?: return false
        window.showView(view.id, takesFocus = true)
      }
    }
    return true
  }

  private fun uri(argument: JsonElement?): JsonObject? = when (argument) {
    is JsonObject -> argument
    is JsonPrimitive -> parseUri(argument.asString)
    else -> null
  }
}
