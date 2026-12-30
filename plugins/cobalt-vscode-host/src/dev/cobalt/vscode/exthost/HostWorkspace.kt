package dev.cobalt.vscode.exthost

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.readAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileDocumentManagerListener
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerEvent
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectFileIndex
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileContentChangeEvent
import com.intellij.openapi.vfs.newvfs.events.VFileCreateEvent
import com.intellij.openapi.vfs.newvfs.events.VFileCopyEvent
import com.intellij.openapi.vfs.newvfs.events.VFileDeleteEvent
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.openapi.vfs.newvfs.events.VFileMoveEvent
import com.intellij.openapi.vfs.newvfs.events.VFilePropertyChangeEvent
import com.intellij.util.concurrency.annotations.RequiresEdt
import dev.cobalt.vscode.ui.WebviewPanelFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TEXT_TAB = 1
private const val WEBVIEW_TAB = 7
private const val WEBVIEW_TYPE_PREFIX = "mainThreadWebview-"

/** The files of the project, the open documents and the editor tabs. */
internal class HostWorkspace(
  private val project: Project,
  private val scope: CoroutineScope,
  private val notifier: HostNotifier,
  private val documents: () -> DocumentLink?,
) : CallGroup {
  private var sentTabs: JsonElement? = null

  @RequiresEdt
  fun start() {
    val connection = project.messageBus.connect(scope)
    connection.subscribe(FileEditorManagerListener.FILE_EDITOR_MANAGER, object : FileEditorManagerListener {
      override fun fileOpened(source: FileEditorManager, file: VirtualFile) = sendTabs()
      override fun fileClosed(source: FileEditorManager, file: VirtualFile) = sendTabs()
      override fun selectionChanged(event: FileEditorManagerEvent) = sendTabs()
    })
    ApplicationManager.getApplication().messageBus.connect(scope).subscribe(VirtualFileManager.VFS_CHANGES, object : BulkFileListener {
      override fun after(events: List<VFileEvent>) = filesChanged(events)
    })
    ApplicationManager.getApplication().messageBus.connect(scope).subscribe(FileDocumentManagerListener.TOPIC, object : FileDocumentManagerListener {
      override fun afterDocumentSaved(document: Document) {
        val file = FileDocumentManager.getInstance().getFile(document) ?: return
        if (file.isInLocalFileSystem) ApplicationManager.getApplication().executeOnPooledThread { ExtensionData.fileSaved(file.toNioPath()) }
        sendTabs()
      }
    })
    sendTabs()
  }

  override suspend fun handle(call: HostCall): RpcValue? {
    when (call.name) {
      "MainThreadDocuments.\$tryOpenDocument" -> {
        withContext(Dispatchers.IO) { readFromDisk(call.objectAt(0)) }
        withContext(Dispatchers.EDT) { documents()?.openDocument(call.objectAt(0)) }
        return RpcValue.Json(call.json(0))
      }
      "MainThreadDocuments.\$tryCreateDocument" -> throw ExtensionHostException("Cobalt cannot create a document without a file yet")
      "MainThreadDocuments.\$trySaveDocument" -> return flag(withContext(Dispatchers.EDT) { documents()?.saveDocument(call.objectAt(0)) == true })
      "MainThreadTextEditors.\$tryShowTextDocument" -> {
        withContext(Dispatchers.IO) { readFromDisk(call.objectAt(0)) }
        val editorId = withContext(Dispatchers.EDT) { documents()?.showDocument(call.objectAt(0), call.objectAt(1)) }
        return editorId?.let { RpcValue.Json(JsonPrimitive(it)) } ?: RpcValue.Undefined
      }
      "MainThreadTextEditors.\$trySetSelections" -> withContext(Dispatchers.EDT) { documents()?.setSelections(call.text(0), call.json(1).objects()) }
      "MainThreadTextEditors.\$tryRevealRange" -> withContext(Dispatchers.EDT) { documents()?.reveal(call.text(0), call.objectAt(1)) }
      "MainThreadEditorTabs.\$closeTab" -> {
        val ids = call.list(0).map(JsonElement::getAsString).toSet()
        withContext(Dispatchers.EDT) {
          val manager = FileEditorManager.getInstance(project)
          manager.openFiles.filter { tabId(it) in ids }.forEach(manager::closeFile)
        }
        return flag(true)
      }
      "MainThreadWorkspace.\$startFileSearch" -> {
        val options = call.objectAt(1)
        val limit = options.get("maxResults")?.takeIf(JsonElement::isJsonPrimitive)?.asInt ?: Int.MAX_VALUE
        val excluded = options.objects("excludePattern").mapNotNull(::patternText)
        val included = options.string("filePattern") ?: patternText(options.objectAt("includePattern")) ?: options.string("includePattern")
        return RpcValue.Json(jsonArray(findFiles(listOfNotNull(included), excluded, call.json(0) as? JsonObject, limit).map { fileUri(it.path) }))
      }
      "MainThreadWorkspace.\$checkExists" -> return flag(call.list(1).any { hasFile(it.asString) })
      "MainThreadWorkspace.\$save" -> {
        withContext(Dispatchers.EDT) { documents()?.saveDocument(call.objectAt(0)) }
        return RpcValue.Json(call.json(0))
      }
      "MainThreadWorkspace.\$saveAll" -> {
        withContext(Dispatchers.EDT) { FileDocumentManager.getInstance().saveAllDocuments() }
        withContext(Dispatchers.IO) { finishWrites() }
        return flag(true)
      }
      // Cobalt starts extensions only in a trusted project.
      "MainThreadWorkspace.\$isResourceTrusted", "MainThreadWorkspace.\$requestResourceTrust", "MainThreadWorkspace.\$requestWorkspaceTrust" -> return flag(true)
      "MainThreadWorkspace.\$loadCertificates" -> return RpcValue.Json(JsonArray())
      "MainThreadWorkspace.\$resolveProxy", "MainThreadWorkspace.\$lookupAuthorization", "MainThreadWorkspace.\$getWorkspaceFolderLocations" -> Unit
      "MainThreadWorkspace.\$validateDetectedEncoding" -> return RpcValue.Json(call.json(1))
      "MainThreadWorkspace.\$resolveEncoding" -> return RpcValue.Json(JsonObject().apply {
        addProperty("encoding", "utf8")
        addProperty("addBOM", false)
      })
      "MainThreadWorkspace.\$resolveDecoding" -> return RpcValue.Json(JsonObject().apply {
        addProperty("preferredEncoding", "utf8")
        addProperty("guessEncoding", false)
        add("candidateGuessEncodings", JsonArray())
      })
      "MainThreadFileSystemEventService.\$watch", "MainThreadFileSystemEventService.\$unwatch" -> Unit
      else -> return null
    }
    return RpcValue.Undefined
  }

  suspend fun hasFile(pattern: String): Boolean = findFiles(listOf(pattern), emptyList(), folder = null, limit = 1).isNotEmpty()

  private fun flag(value: Boolean) = RpcValue.Json(JsonPrimitive(value))

  private fun patternText(pattern: JsonObject?): String? = pattern?.string("pattern")

  /** Files that the project excludes, for example build output, are not in the result. */
  private suspend fun findFiles(included: List<String>, excluded: List<String>, folder: JsonObject?, limit: Int): List<VirtualFile> {
    val includedPatterns = included.map(::globToRegex)
    val excludedPatterns = excluded.map(::globToRegex)
    val folderPath = folder?.let(::pathOf)?.toString()?.replace('\\', '/')
    return readAction {
      val index = ProjectFileIndex.getInstance(project)
      val files = mutableListOf<VirtualFile>()
      index.iterateContent { file ->
        val root = index.getContentRootForFile(file)
        val path = if (folderPath != null) file.path.removePrefix("$folderPath/").takeIf { it != file.path } else root?.let { VfsUtilCore.getRelativePath(file, it) }
        if (!file.isDirectory && path != null && (includedPatterns.isEmpty() || includedPatterns.any { it.matches(path) }) && excludedPatterns.none { it.matches(path) }) files.add(file)
        files.size < limit
      }
      files
    }
  }

  private fun filesChanged(events: List<VFileEvent>) {
    val created = mutableListOf<String>()
    val changed = mutableListOf<String>()
    val deleted = mutableListOf<String>()
    for (event in events) {
      when (event) {
        is VFileContentChangeEvent -> changed.add(event.path)
        is VFileCreateEvent, is VFileCopyEvent -> created.add(event.path)
        is VFileDeleteEvent -> deleted.add(event.path)
        is VFileMoveEvent -> {
          deleted.add(event.oldPath)
          created.add(event.newPath)
        }
        is VFilePropertyChangeEvent -> if (event.isRename) {
          deleted.add(event.oldPath)
          created.add(event.newPath)
        }
      }
    }
    val folder = "${project.basePath ?: return}/"
    val changes = JsonObject()
    for ((key, paths) in mapOf("created" to created, "changed" to changed, "deleted" to deleted)) {
      changes.add(key, jsonArray(paths.filter { it.startsWith(folder) }.map(::fileUri)))
    }
    if (changes.entrySet().any { (_, uris) -> !uris.asJsonArray.isEmpty }) notifier.notify("ExtHostFileSystemEventService", "\$onFileEvent", changes)
  }

  /** VS Code always has one group of editors. Some extensions wait in their start until they see it. */
  private fun sendTabs() {
    if (project.isDisposed) return
    val manager = FileEditorManager.getInstance(project)
    val selected = manager.selectedFiles.firstOrNull()
    val group = JsonObject().apply {
      addProperty("isActive", true)
      addProperty("viewColumn", 0)
      addProperty("groupId", 0)
      add("tabs", jsonArray(manager.openFiles.map { tab(it, it == selected) }))
    }
    val tabs = jsonArray(listOf(group))
    if (tabs == sentTabs) return
    sentTabs = tabs
    notifier.notify("ExtHostEditorTabs", "\$acceptEditorTabModel", tabs)
  }

  private fun tab(file: VirtualFile, isActive: Boolean) = JsonObject().apply {
    addProperty("id", tabId(file))
    addProperty("label", file.presentableName)
    addProperty("isActive", isActive)
    addProperty("isPinned", false)
    addProperty("isPreview", false)
    addProperty("isDirty", FileDocumentManager.getInstance().isFileModified(file))
    add("input", JsonObject().apply {
      if (file is WebviewPanelFile) {
        addProperty("kind", WEBVIEW_TAB)
        addProperty("viewType", WEBVIEW_TYPE_PREFIX + file.page.webview.viewType)
      }
      else if (file.isInLocalFileSystem) {
        addProperty("kind", TEXT_TAB)
        add("uri", fileUri(file.path))
      }
      else addProperty("kind", 0)
    })
  }

  private fun tabId(file: VirtualFile): String = if (file is WebviewPanelFile) file.page.webview.handle else file.url
}
