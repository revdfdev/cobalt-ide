package dev.cobalt.vscode.exthost

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import com.intellij.openapi.application.EDT
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.util.concurrency.annotations.RequiresEdt
import dev.cobalt.vscode.CobaltVsCodeBundle
import dev.cobalt.vscode.ui.WebviewPage
import dev.cobalt.vscode.ui.WebviewPanelFile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private val LOG = logger<HostWebviews>()
private const val WEBVIEWS = "ExtHostWebviews"
private const val VIEWS = "ExtHostWebviewViews"
private const val PANELS = "ExtHostWebviewPanels"

/** What a page may do. The extension can change it at any time. */
internal class WebviewOptions(json: JsonObject, defaultRoots: List<Path>) {
  val allowsScripts: Boolean = json.get("enableScripts")?.takeIf(JsonElement::isJsonPrimitive)?.asBoolean == true
  /** The page reads only the files in these folders. */
  val localRoots: List<Path> = (json.get("localResourceRoots") as? JsonArray)?.objects()?.filter { it.string("scheme") == "file" }?.map(::pathOf) ?: defaultRoots
  private val commandUris = json.get("enableCommandUris")

  fun allowsCommand(id: String): Boolean = when (commandUris) {
    is JsonArray -> commandUris.any { it.isJsonPrimitive && it.asString == id }
    is JsonPrimitive -> commandUris.isBoolean && commandUris.asBoolean
    else -> false
  }
}

/** The connection of one page with its extension. */
internal class Webview(
  val handle: String,
  val viewType: String,
  @Volatile var options: WebviewOptions,
  val savedState: String?,
  private val host: HostWebviews,
) {
  fun received(message: String, buffers: List<ByteArray>) = host.received(this, message, buffers)
  fun stateChanged(state: String) = host.stateChanged(this, state)
  fun linkClicked(uri: String) = host.linkClicked(this, uri)
}

/** The views of the side bar and the editor tabs that show pages of the extension. The pages belong to the EDT. */
internal class HostWebviews(
  private val project: Project,
  private val extension: ExtensionDescription,
  private val data: ExtensionData,
  private val connection: ExtensionHostConnection,
  private val scope: CoroutineScope,
  private val activate: suspend (String) -> Unit,
  private val openUri: suspend (String, WebviewOptions) -> Unit,
  private val showView: (String, Boolean) -> Unit,
) : CallGroup {
  private val providers = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
  private val pages = HashMap<String, WebviewPage>()
  private val viewHandles = HashMap<String, String>()
  private val panelFiles = HashMap<String, WebviewPanelFile>()
  private val defaultRoots = listOfNotNull(extension.folder, project.basePath?.let(Path::of))
  private var isClosed = false

  override suspend fun handle(call: HostCall): RpcValue? {
    when (call.name) {
      "MainThreadWebviewViews.\$registerWebviewViewProvider" -> provider(call.text(1)).complete(Unit)
      "MainThreadWebviewViews.\$unregisterWebviewViewProvider" -> providers.remove(call.text(0))
      "MainThreadWebviewViews.\$show" -> {
        val handle = call.text(0)
        val viewId = withContext(Dispatchers.EDT) { viewHandles.entries.find { it.value == handle }?.key }
        viewId?.let { showView(it, !call.flag(1)) }
      }
      "MainThreadWebviews.\$setHtml" -> withPage(call.text(0)) { it.setHtml(call.text(1)) }
      "MainThreadWebviews.\$setOptions" -> withPage(call.text(0)) { it.webview.options = WebviewOptions(call.objectAt(1), defaultRoots) }
      "MainThreadWebviews.\$postMessage" -> {
        val isSent = withPage(call.text(0)) { it.postMessage(call.text(1), call.buffersFrom(2)) }
        return RpcValue.Json(JsonPrimitive(isSent))
      }
      "MainThreadWebviewPanels.\$createWebviewPanel" -> withContext(Dispatchers.EDT) { createPanel(call.text(1), call.text(2), call.objectAt(3), call.objectAt(4)) }
      "MainThreadWebviewPanels.\$disposeWebview" -> withContext(Dispatchers.EDT) { panelFiles[call.text(0)]?.close(project) }
      "MainThreadWebviewPanels.\$reveal" -> withContext(Dispatchers.EDT) {
        panelFiles[call.text(0)]?.open(project, call.objectAt(1).get("preserveFocus")?.asBoolean != true)
      }
      "MainThreadWebviewPanels.\$setTitle" -> withContext(Dispatchers.EDT) { panelFiles[call.text(0)]?.changeTitle(project, call.text(1)) }
      else -> return null
    }
    return RpcValue.Undefined
  }

  /** Returns the page of the view. The extension fills a new page after it starts. */
  @RequiresEdt
  fun viewPage(view: ContributedView): WebviewPage {
    viewHandles[view.id]?.let { return pages.getValue(it) }
    val webview = Webview(UUID.randomUUID().toString(), view.id, WebviewOptions(JsonObject(), defaultRoots), data.webviewState(view.id), this)
    val page = WebviewPage(webview)
    pages[webview.handle] = page
    viewHandles[view.id] = webview.handle
    scope.launch {
      try {
        activate("onView:${view.id}")
        provider(view.id).await()
        connection.call(VIEWS, "\$resolveWebviewView", JsonPrimitive(webview.handle), JsonPrimitive(view.id), JsonPrimitive(view.name), stateJson(webview.savedState), isCancellable = true)
      }
      catch (e: ExtensionHostException) {
        LOG.info("The extension cannot show the view ${view.id}: ${e.message}")
        withContext(Dispatchers.EDT) { page.showError(CobaltVsCodeBundle.message("vscode.view.failed", view.name, e.message.orEmpty())) }
      }
    }
    return page
  }

  @RequiresEdt
  fun setViewVisible(viewId: String, isVisible: Boolean) {
    val handle = viewHandles[viewId] ?: return
    // The extension host knows the page only after the extension registered it.
    if (providers[viewId]?.isCompleted == true && !isClosed) connection.notify(VIEWS, "\$onDidChangeWebviewViewVisibility", JsonPrimitive(handle), JsonPrimitive(isVisible))
  }

  private fun createPanel(handle: String, viewType: String, initData: JsonObject, showOptions: JsonObject) {
    val webview = Webview(handle, viewType, WebviewOptions(initData.objectAt("webviewOptions") ?: JsonObject(), defaultRoots), savedState = null, this)
    val page = WebviewPage(webview)
    pages[handle] = page
    val file = WebviewPanelFile(page, initData.string("title") ?: viewType, object : WebviewPanelFile.Listener {
      override fun stateChanged(isActive: Boolean, isVisible: Boolean) = panelStateChanged(handle, isActive, isVisible)
      override fun closed() = panelClosed(handle)
    })
    panelFiles[handle] = file
    file.open(project, showOptions.get("preserveFocus")?.asBoolean != true)
  }

  private fun panelStateChanged(handle: String, isActive: Boolean, isVisible: Boolean) {
    if (isClosed || handle !in panelFiles) return
    val state = JsonObject().apply {
      addProperty("active", isActive)
      addProperty("visible", isVisible)
      addProperty("position", 0)
    }
    connection.notify(PANELS, "\$onDidChangeWebviewPanelViewStates", JsonObject().apply { add(handle, state) })
  }

  private fun panelClosed(handle: String) {
    panelFiles.remove(handle) ?: return
    pages.remove(handle)?.let(Disposer::dispose)
    if (!isClosed) connection.notify(PANELS, "\$onDidDisposeWebviewPanel", JsonPrimitive(handle))
  }

  fun received(webview: Webview, message: String, buffers: List<ByteArray>) {
    val references = JsonArray().apply { buffers.indices.forEach { index -> add(bufferReference(index)) } }
    connection.notifyValues(WEBVIEWS, "\$onMessage", listOf(
      RpcValue.Json(JsonPrimitive(webview.handle)),
      RpcValue.Json(JsonPrimitive(message)),
      RpcValue.JsonWithBuffers(references, buffers),
    ))
  }

  fun stateChanged(webview: Webview, state: String) {
    if (viewHandles[webview.viewType] == webview.handle) scope.launch { data.setWebviewState(webview.viewType, state) }
  }

  fun linkClicked(webview: Webview, uri: String) {
    scope.launch { openUri(uri, webview.options) }
  }

  /** Closes all pages. The extension host is gone, so nobody gets a message. */
  @RequiresEdt
  fun close() {
    isClosed = true
    panelFiles.values.toList().forEach { it.close(project) }
    pages.values.toList().forEach(Disposer::dispose)
    pages.clear()
    viewHandles.clear()
  }

  private fun provider(viewType: String) = providers.computeIfAbsent(viewType) { CompletableDeferred() }

  /** Returns `false` if the page is closed. */
  private suspend fun withPage(handle: String, action: (WebviewPage) -> Unit): Boolean = withContext(Dispatchers.EDT) {
    val page = pages[handle]
    if (page != null) action(page)
    page != null
  }

  private fun stateJson(state: String?): JsonElement = try {
    state?.let(JsonParser::parseString) ?: JsonNull.INSTANCE
  }
  catch (e: JsonParseException) {
    LOG.warn("The saved state of a page is not JSON", e)
    JsonNull.INSTANCE
  }
}
