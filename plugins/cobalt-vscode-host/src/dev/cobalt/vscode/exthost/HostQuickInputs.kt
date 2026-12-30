package dev.cobalt.vscode.exthost

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.intellij.openapi.application.EDT
import com.intellij.openapi.project.Project
import com.intellij.util.concurrency.annotations.RequiresEdt
import dev.cobalt.vscode.ui.QuickInputItem
import dev.cobalt.vscode.ui.QuickInputPopup
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val QUICK_INPUTS = "ExtHostQuickOpen"

/** The pick lists and the input fields of an extension. Only the EDT uses the maps. */
internal class HostQuickInputs(private val project: Project, private val connection: ExtensionHostConnection, private val scope: CoroutineScope) : CallGroup {
  private val lists = HashMap<Int, QuickInputPopup>()
  private val sessions = HashMap<Int, QuickInputPopup>()

  override suspend fun handle(call: HostCall): RpcValue? {
    if (!call.name.startsWith("MainThreadQuickOpen.")) return null
    return withContext(Dispatchers.EDT) {
      when (call.method) {
        "\$show" -> return@withContext pick(call.number(0), call.objectAt(1))
        "\$setItems" -> lists[call.number(0)]?.setItems(items(call.json(1)))
        "\$setError" -> lists[call.number(0)]?.close()
        "\$input" -> return@withContext input(call.objectAt(0), call.flag(1))
        "\$createOrUpdate" -> update(call.objectAt(0))
        "\$dispose" -> sessions.remove(call.number(0))?.dispose()
        else -> return@withContext null
      }
      RpcValue.Undefined
    }
  }

  private suspend fun pick(instance: Int, options: JsonObject): RpcValue {
    val answer = CompletableDeferred<RpcValue>()
    val picksMany = options.get("canPickMany")?.asBoolean == true
    val popup = QuickInputPopup(project, hasList = true, object : QuickInputPopup.Listener {
      override fun activeChanged(handles: List<Int>) {
        handles.firstOrNull()?.let { connection.notify(QUICK_INPUTS, "\$onItemSelected", JsonPrimitive(it)) }
      }

      override fun accepted(popup: QuickInputPopup) {
        val handles = popup.selectedHandles()
        if (!picksMany && handles.isEmpty()) return
        answer.complete(RpcValue.Json(if (picksMany) jsonArray(handles.map(::JsonPrimitive)) else JsonPrimitive(handles.first())))
        popup.close()
      }

      override fun hidden() {
        answer.complete(RpcValue.Undefined)
      }
    })
    popup.setOptions(options)
    lists[instance] = popup
    popup.show()
    return awaitAnswer(answer, popup) { lists.remove(instance) }
  }

  private suspend fun input(options: JsonObject, isValidated: Boolean): RpcValue {
    val answer = CompletableDeferred<RpcValue>()
    var validation: Job? = null
    var isValid = true
    fun validate(popup: QuickInputPopup, text: String, afterwards: () -> Unit = {}) {
      validation?.cancel()
      validation = scope.launch(Dispatchers.EDT) {
        val problem = if (isValidated) connection.call(QUICK_INPUTS, "\$validateInput", JsonPrimitive(text)).json() else null
        val message = if (problem is JsonObject) problem.string("content") else problem?.takeIf { it.isJsonPrimitive }?.asString
        isValid = message.isNullOrEmpty() || problem is JsonObject && problem.get("severity")?.asInt != ERROR_SEVERITY
        popup.setProblem(message)
        afterwards()
      }
    }
    lateinit var popup: QuickInputPopup
    popup = QuickInputPopup(project, hasList = false, object : QuickInputPopup.Listener {
      override fun valueChanged(text: String) {
        if (isValidated) validate(popup, text)
      }

      override fun accepted(popup: QuickInputPopup) = validate(popup, popup.text) {
        if (isValid) {
          answer.complete(RpcValue.Json(JsonPrimitive(popup.text)))
          popup.close()
        }
      }

      override fun hidden() {
        validation?.cancel()
        answer.complete(RpcValue.Undefined)
      }
    })
    popup.setOptions(options)
    popup.show()
    return awaitAnswer(answer, popup) {}
  }

  /** The extension can cancel its question. Then the popup must close too. */
  private suspend fun awaitAnswer(answer: CompletableDeferred<RpcValue>, popup: QuickInputPopup, afterwards: () -> Unit): RpcValue =
    try {
      answer.await()
    }
    finally {
      withContext(NonCancellable + Dispatchers.EDT) {
        afterwards()
        popup.dispose()
      }
    }

  private fun update(parameters: JsonObject) {
    val id = parameters.get("id").asInt
    val popup = sessions.getOrPut(id) { QuickInputPopup(project, parameters.string("type") == "quickPick", SessionListener(id)) }
    if (parameters.has("items")) popup.setItems(items(parameters.get("items")))
    popup.setOptions(parameters)
    when (parameters.get("visible")?.asBoolean) {
      true -> popup.show()
      false -> popup.close()
      null -> Unit
    }
  }

  private inner class SessionListener(id: Int) : QuickInputPopup.Listener {
    private val sessionId = JsonPrimitive(id)

    private fun send(method: String, vararg arguments: JsonElement) = connection.notify(QUICK_INPUTS, method, sessionId, *arguments)

    override fun valueChanged(text: String) = send("\$onDidChangeValue", JsonPrimitive(text))
    override fun activeChanged(handles: List<Int>) = send("\$onDidChangeActive", jsonArray(handles.map(::JsonPrimitive)))
    override fun checkedChanged(handles: List<Int>) = send("\$onDidChangeSelection", jsonArray(handles.map(::JsonPrimitive)))
    override fun buttonPressed(handle: Int) = send("\$onDidTriggerButton", JsonPrimitive(handle))
    override fun hidden() = send("\$onDidHide")

    override fun accepted(popup: QuickInputPopup) {
      send("\$onDidChangeSelection", jsonArray(popup.selectedHandles().map(::JsonPrimitive)))
      send("\$onDidAccept")
    }
  }

  private fun items(json: JsonElement): List<QuickInputItem> {
    var separator: String? = null
    return (json as? JsonArray).objects().mapNotNull { item ->
      if (item.string("type") == "separator") {
        separator = item.string("label").orEmpty()
        return@mapNotNull null
      }
      QuickInputItem(
        item.get("handle").asInt, withoutIcons(item.string("label")), withoutIcons(item.string("description")), withoutIcons(item.string("detail")),
        isPicked = item.get("picked")?.asBoolean == true, isAlwaysShown = item.get("alwaysShow")?.asBoolean == true, separator,
      ).also { separator = null }
    }
  }

  /** Called when the extension host stops. */
  @RequiresEdt
  fun close() {
    (lists.values + sessions.values).toList().forEach(QuickInputPopup::dispose)
    lists.clear()
    sessions.clear()
  }

  private companion object {
    const val ERROR_SEVERITY = 3
    val ICON = Regex("""\$\([a-z0-9~-]+\)\s*""")

    /** A text of VS Code can hold icons such as `$(check)`. */
    fun withoutIcons(text: String?): String = text.orEmpty().replace(ICON, "")
  }
}
