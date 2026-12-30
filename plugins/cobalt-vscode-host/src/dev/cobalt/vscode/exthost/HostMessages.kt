package dev.cobalt.vscode.exthost

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.intellij.CommonBundle
import com.intellij.ide.BrowserUtil
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.EDT
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptor
import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.platform.ide.progress.TaskCancellation
import com.intellij.platform.ide.progress.withBackgroundProgress
import com.intellij.platform.util.progress.reportRawProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.coroutineContext

private val LOG = logger<HostMessages>()
private const val WARNING = 2
private const val ERROR = 3
private const val COMPLETE_PERCENT = 100.0
private val APP_SCHEMES = setOf("cobalt", "vscode")
private val WEB_SCHEMES = setOf("http", "https", "mailto")

/** Messages, file dialogs, links, the clipboard and the progress of an extension. */
internal class HostMessages(
  private val project: Project,
  private val extension: ExtensionDescription,
  private val connection: ExtensionHostConnection,
  private val scope: CoroutineScope,
  private val openFile: suspend (JsonObject) -> Unit,
) : CallGroup {
  private class Progress(val steps: Channel<JsonObject> = Channel(Channel.UNLIMITED))

  private val progresses = ConcurrentHashMap<Int, Progress>()
  private val uriHandlers: MutableSet<Int> = ConcurrentHashMap.newKeySet()

  override suspend fun handle(call: HostCall): RpcValue? {
    when (call.name) {
      "MainThreadMessageService.\$showMessage" -> return showMessage(call)
      "MainThreadDialogs.\$showOpenDialog" -> return chooseFiles(call.objectAt(0))
      "MainThreadDialogs.\$showSaveDialog" -> return chooseSaveFile(call.objectAt(0))
      "MainThreadWindow.\$getInitialState" -> return RpcValue.Json(JsonObject().apply {
        addProperty("isFocused", true)
        addProperty("isActive", true)
      })
      "MainThreadWindow.\$openUri" -> return RpcValue.Json(JsonPrimitive(open(call.objectAt(0), call.textOrNull(1))))
      "MainThreadWindow.\$asExternalUri", "MainThreadUrls.\$createAppUri", "MainThreadExtensionService.\$asBrowserUri" -> return RpcValue.Json(call.json(0))
      "MainThreadUrls.\$registerUriHandler" -> uriHandlers.add(call.number(0))
      "MainThreadUrls.\$unregisterUriHandler" -> uriHandlers.remove(call.number(0))
      "MainThreadClipboard.\$readText" ->
        return RpcValue.Json(JsonPrimitive(withContext(Dispatchers.EDT) { CopyPasteManager.getInstance().getContents<String>(DataFlavor.stringFlavor) }.orEmpty()))
      "MainThreadClipboard.\$writeText" -> withContext(Dispatchers.EDT) { CopyPasteManager.getInstance().setContents(StringSelection(call.text(0))) }
      "MainThreadProgress.\$startProgress" -> startProgress(call.number(0), call.objectAt(1))
      "MainThreadProgress.\$progressReport" -> progresses[call.number(0)]?.steps?.trySend(call.objectAt(1))
      "MainThreadProgress.\$progressEnd" -> progresses.remove(call.number(0))?.steps?.close()
      else -> return null
    }
    return RpcValue.Undefined
  }

  /** [text] is the exact address when the extension gave one. */
  suspend fun open(uri: JsonObject, text: String? = null): Boolean {
    when (uri.string("scheme")) {
      in WEB_SCHEMES -> BrowserUtil.browse(text ?: uriText(uri))
      "file" -> openFile(uri)
      in APP_SCHEMES -> {
        if (!uri.string("authority").equals(extension.id, ignoreCase = true) || uriHandlers.isEmpty()) return false
        uriHandlers.forEach { connection.notify("ExtHostUrls", "\$handleExternalUri", JsonPrimitive(it), uri) }
      }
      else -> return false
    }
    return true
  }

  private suspend fun showMessage(call: HostCall): RpcValue {
    val severity = call.number(0)
    val options = call.objectAt(2)
    val buttons = call.list(3).filterIsInstance<JsonObject>()
    val title = options.objectAt("source")?.string("label") ?: extension.displayName
    val button = if (options.get("modal")?.asBoolean == true) {
      showDialog(severity, title, listOfNotNull(call.text(1), options.string("detail")).joinToString("\n\n"), buttons)
    }
    else showNotification(severity, title, call.text(1), buttons)
    return button?.let { RpcValue.Json(it.get("handle")) } ?: RpcValue.Undefined
  }

  private suspend fun showDialog(severity: Int, title: String, text: String, buttons: List<JsonObject>): JsonObject? = withContext(Dispatchers.EDT) {
    val names = when {
      buttons.isEmpty() -> listOf(CommonBundle.getOkButtonText())
      buttons.any(::isCloseButton) -> buttons.map { it.string("title").orEmpty() }
      else -> buttons.map { it.string("title").orEmpty() } + CommonBundle.getCancelButtonText()
    }
    val icon = when (severity) {
      ERROR -> Messages.getErrorIcon()
      WARNING -> Messages.getWarningIcon()
      else -> Messages.getInformationIcon()
    }
    val index = Messages.showDialog(project, text, title, names.toTypedArray(), 0, icon)
    buttons.getOrNull(index) ?: buttons.find(::isCloseButton)
  }

  private suspend fun showNotification(severity: Int, title: String, text: String, buttons: List<JsonObject>): JsonObject? {
    val type = when (severity) {
      ERROR -> NotificationType.ERROR
      WARNING -> NotificationType.WARNING
      else -> NotificationType.INFORMATION
    }
    // A notification shows HTML, but an extension sends plain text.
    val notification = NotificationGroupManager.getInstance().getNotificationGroup("Cobalt VS Code Host")
      .createNotification(StringUtil.escapeXmlEntities(title), StringUtil.escapeXmlEntities(text), type)
    if (buttons.isEmpty()) {
      notification.notify(project)
      return null
    }
    val answer = CompletableDeferred<JsonObject?>()
    for (button in buttons) notification.addAction(NotificationAction.createSimpleExpiring(button.string("title").orEmpty()) { answer.complete(button) })
    notification.whenExpired { answer.complete(null) }
    notification.isImportant = true
    notification.notify(project)
    try {
      return answer.await()
    }
    finally {
      notification.expire()
    }
  }

  private fun isCloseButton(button: JsonObject) = button.get("isCloseAffordance")?.asBoolean == true

  private suspend fun chooseFiles(options: JsonObject): RpcValue {
    val choosesFolders = options.get("canSelectFolders")?.asBoolean == true
    val choosesFiles = options.get("canSelectFiles")?.asBoolean ?: !choosesFolders
    val descriptor = FileChooserDescriptor(choosesFiles, choosesFolders, false, false, false, options.get("canSelectMany")?.asBoolean == true)
    options.string("title")?.let(descriptor::withTitle)
    val fileExtensions = options.objectAt("filters")?.entrySet().orEmpty().flatMap { (_, names) -> names.asJsonArray.map(JsonElement::getAsString) }
    if (fileExtensions.isNotEmpty() && "*" !in fileExtensions) descriptor.withFileFilter { it.extension in fileExtensions }
    val start = options.objectAt("defaultUri")?.let(::pathOf)?.let { withContext(Dispatchers.IO) { LocalFileSystem.getInstance().refreshAndFindFileByNioFile(it) } }
    val files = withContext(Dispatchers.EDT) { FileChooser.chooseFiles(descriptor, project, start) }
    return if (files.isEmpty()) RpcValue.Undefined else RpcValue.Json(jsonArray(files.map { fileUri(it.path) }))
  }

  private suspend fun chooseSaveFile(options: JsonObject): RpcValue {
    val start = options.objectAt("defaultUri")?.let(::pathOf)
    val folder = withContext(Dispatchers.IO) { if (start != null && Files.isDirectory(start)) start else start?.parent } ?: project.basePath?.let(Path::of)
    val descriptor = FileSaverDescriptor(options.string("title").orEmpty(), "")
    val file = withContext(Dispatchers.EDT) {
      FileChooserFactory.getInstance().createSaveFileDialog(descriptor, project).save(folder, start?.takeIf { it != folder }?.fileName?.toString())
    }
    return file?.let { RpcValue.Json(fileUri(it.file.toPath())) } ?: RpcValue.Undefined
  }

  /** A view shows its own progress, so only a progress with a title gets a place in the status bar. */
  private fun startProgress(handle: Int, options: JsonObject) {
    val title = options.string("title")?.takeIf { it.isNotBlank() } ?: return
    val progress = Progress()
    progresses[handle] = progress
    val cancellation = if (options.get("cancellable")?.asBoolean == true) TaskCancellation.cancellable() else TaskCancellation.nonCancellable()
    scope.launch {
      try {
        withBackgroundProgress(project, title, cancellation) {
          reportRawProgress { reporter ->
            var percent = 0.0
            for (step in progress.steps) {
              step.string("message")?.let(reporter::text)
              percent += step.get("increment")?.takeIf(JsonElement::isJsonPrimitive)?.asDouble ?: continue
              reporter.fraction((percent / COMPLETE_PERCENT).coerceIn(0.0, 1.0))
            }
          }
        }
      }
      catch (e: CancellationException) {
        // The user canceled the progress, not the whole extension.
        coroutineContext.ensureActive()
        LOG.debug(e)
        connection.notify("ExtHostProgress", "\$acceptProgressCanceled", JsonPrimitive(handle))
      }
    }
  }
}
