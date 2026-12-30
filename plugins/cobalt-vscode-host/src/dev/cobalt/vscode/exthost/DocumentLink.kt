package dev.cobalt.vscode.exthost

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.runWriteAction
import com.intellij.openapi.command.CommandProcessor
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.CaretState
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.ScrollType
import com.intellij.openapi.editor.event.CaretEvent
import com.intellij.openapi.editor.event.CaretListener
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.SelectionEvent
import com.intellij.openapi.editor.event.SelectionListener
import com.intellij.openapi.editor.ex.PrioritizedDocumentListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileDocumentManagerListener
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerEvent
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.fileEditor.TextEditor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.ReadonlyStatusHandler
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.AsyncableFileSystem
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.openapi.vfs.newvfs.events.VFileMoveEvent
import com.intellij.openapi.vfs.newvfs.events.VFilePropertyChangeEvent
import com.intellij.util.concurrency.annotations.RequiresEdt
import dev.cobalt.vscode.CobaltVsCodeBundle
import java.io.IOException
import java.nio.file.Path

private const val DOCUMENTS_AND_EDITORS = "ExtHostDocumentsAndEditors"
private const val DOCUMENTS = "ExtHostDocuments"
private const val EDITORS = "ExtHostEditors"
private const val MAX_READ_FILES = 100

/** One replacement in the text before all edits. Lines and columns count from 1, as in VS Code. */
internal data class HostTextEdit(val startLine: Int, val startColumn: Int, val endLine: Int, val endColumn: Int, val text: String)

/** A part of a `WorkspaceEdit`. */
internal sealed interface HostEdit

internal class HostDocumentEdit(val uri: JsonObject, val expectedVersion: Int?, val edits: List<HostTextEdit>) : HostEdit

/** Creates [newPath], deletes [oldPath], or moves [oldPath] to [newPath] when both are set. */
internal class HostFileEdit(
  val oldPath: Path?,
  val newPath: Path?,
  val contents: ByteArray? = null,
  val overwrites: Boolean = false,
  val ignoresExisting: Boolean = false,
  val ignoresMissing: Boolean = false,
  val isRecursive: Boolean = false,
) : HostEdit

/** Reads a new or changed file from the disk, so that the IDE knows it. Do not call it on the EDT. */
internal fun readFromDisk(uri: JsonObject) {
  LocalFileSystem.getInstance().refreshAndFindFileByNioFile(pathOf(uri))?.let { VfsUtil.markDirtyAndRefresh(false, false, false, it) }
}

/** The IDE writes files in the background. An extension reads them right after a save or an edit, so the writes must be complete. */
internal fun finishWrites() {
  (LocalFileSystem.getInstance() as? AsyncableFileSystem)?.fsync()
}

/**
 * Keeps the extension host up to date with the open documents, the visible editors and their selections, and applies its edits.
 * VS Code counts columns in UTF-16 units, as IntelliJ does.
 */
internal class DocumentLink(
  private val project: Project,
  private val notifier: HostNotifier,
  private val languageOf: (VirtualFile) -> String,
) : Disposable {
  private val openDocuments = LinkedHashMap<VirtualFile, OpenDocument>()
  private val visibleEditors = LinkedHashMap<Editor, VisibleEditor>()
  /** The files that an extension reads and no editor shows. The oldest one leaves first. */
  private val readFiles = LinkedHashMap<VirtualFile, Document>()
  private var activeEditorId: String? = null
  private var lastEditorNumber = 0

  /** Called on the EDT when a document of this language opens. */
  var languageListener: (String) -> Unit = {}

  @RequiresEdt
  fun start() {
    val connection = project.messageBus.connect(this)
    connection.subscribe(FileEditorManagerListener.FILE_EDITOR_MANAGER, object : FileEditorManagerListener {
      override fun fileOpened(source: FileEditorManager, file: VirtualFile) = update()
      override fun fileClosed(source: FileEditorManager, file: VirtualFile) = update()
      override fun selectionChanged(event: FileEditorManagerEvent) = update()
    })
    ApplicationManager.getApplication().messageBus.connect(this).subscribe(FileDocumentManagerListener.TOPIC, object : FileDocumentManagerListener {
      override fun afterDocumentSaved(document: Document) {
        val savedDocument = openDocuments.values.find { it.document == document } ?: return
        finishWrites()
        notifier.notify(DOCUMENTS, "\$acceptModelSaved", savedDocument.uri)
      }
    })
    ApplicationManager.getApplication().messageBus.connect(this).subscribe(VirtualFileManager.VFS_CHANGES, object : BulkFileListener {
      override fun after(events: List<VFileEvent>) {
        if (events.any { it is VFileMoveEvent || it is VFilePropertyChangeEvent && it.isRename }) update()
      }
    })
    update()
  }

  /** Sends the difference between the state of the IDE and the state that the extension host knows. */
  private fun update() {
    if (project.isDisposed) return
    val manager = FileEditorManager.getInstance(project)
    val shownFiles = manager.allEditors.filterIsInstance<TextEditor>()
      .mapNotNull { editor -> editor.file?.takeIf { it.isInLocalFileSystem }?.let { it to editor.editor.document } }.toMap()
    val openFiles = readFiles.filterKeys { it.isValid } + shownFiles
    val shownEditors = manager.selectedEditors.filterIsInstance<TextEditor>()
      .filter { it.file in openFiles }.associate { it.editor to it.file }

    // As in VS Code, a renamed file is a new document.
    val removedDocuments = openDocuments.filter { (file, document) -> file !in openFiles || document.path != file.path }
    val removedEditors = visibleEditors.filter { (editor, visibleEditor) -> editor !in shownEditors || visibleEditor.document.file in removedDocuments }
    removedDocuments.keys.forEach(openDocuments::remove)
    removedEditors.keys.forEach(visibleEditors::remove)
    val addedDocuments = openFiles.filterKeys { it !in openDocuments }.map { (file, document) -> OpenDocument(file, document) }
    addedDocuments.forEach { openDocuments[it.file] = it }
    val addedEditors = shownEditors.filterKeys { it !in visibleEditors }.map { (editor, file) -> VisibleEditor("editor-${++lastEditorNumber}", editor, openDocuments.getValue(file)) }
    addedEditors.forEach { visibleEditors[it.editor] = it }
    val newActiveEditorId = manager.selectedTextEditor?.let(visibleEditors::get)?.id

    val delta = JsonObject()
    if (removedDocuments.isNotEmpty()) delta.add("removedDocuments", jsonArray(removedDocuments.values.map { it.uri }))
    if (addedDocuments.isNotEmpty()) delta.add("addedDocuments", jsonArray(addedDocuments.map { it.toJson() }))
    if (removedEditors.isNotEmpty()) delta.add("removedEditors", jsonArray(removedEditors.values.map { JsonPrimitive(it.id) }))
    if (addedEditors.isNotEmpty()) delta.add("addedEditors", jsonArray(addedEditors.map { it.toJson() }))
    if (newActiveEditorId != activeEditorId) {
      activeEditorId = newActiveEditorId
      delta.add("newActiveEditor", newActiveEditorId?.let(::JsonPrimitive) ?: JsonNull.INSTANCE)
    }
    if (!delta.isEmpty) notifier.notify(DOCUMENTS_AND_EDITORS, "\$acceptDocumentsAndEditorsDelta", delta)
    (removedDocuments.values + removedEditors.values).forEach(Disposer::dispose)
    addedDocuments.map { it.language }.distinct().forEach(languageListener)
  }

  /** Opens the document for the extension only. The editor does not show it. */
  @RequiresEdt
  fun openDocument(uri: JsonObject) {
    val file = findFile(pathOf(uri).toString().replace('\\', '/')) ?: throw ExtensionHostException("The file ${uri.string("path")} does not exist")
    val document = FileDocumentManager.getInstance().getDocument(file) ?: throw ExtensionHostException("${uri.string("path")} is not a text file")
    readFiles.remove(file)
    readFiles[file] = document
    if (readFiles.size > MAX_READ_FILES) readFiles.remove(readFiles.keys.first())
    update()
  }

  /** Shows the file and returns the ID of its editor, or `null` if the file has no text editor. */
  @RequiresEdt
  fun showDocument(uri: JsonObject, options: JsonObject): String? {
    val file = findFile(pathOf(uri).toString().replace('\\', '/')) ?: throw ExtensionHostException("The file ${uri.string("path")} does not exist")
    val selection = options.objectAt("selection")
    val descriptor = if (selection == null) OpenFileDescriptor(project, file)
    else OpenFileDescriptor(project, file, selection.get("startLineNumber").asInt - 1, selection.get("startColumn").asInt - 1)
    FileEditorManager.getInstance(project).openTextEditor(descriptor, options.get("preserveFocus")?.asBoolean != true)
    update()
    return visibleEditors.values.find { it.document.file == file }?.id
  }

  @RequiresEdt
  fun saveDocument(uri: JsonObject): Boolean {
    val document = openDocuments.values.find { it.uri.string("path") == uri.string("path") }?.document ?: return false
    FileDocumentManager.getInstance().saveDocument(document)
    return true
  }

  @RequiresEdt
  fun setSelections(editorId: String, selections: List<JsonObject>) {
    val editor = visibleEditors.values.find { it.id == editorId }?.editor ?: throw ExtensionHostException("The editor $editorId is closed")
    editor.caretModel.caretsAndSelections = selections.map { selection ->
      val anchor = offset(editor.document, selection.get("selectionStartLineNumber").asInt, selection.get("selectionStartColumn").asInt)
      val caret = offset(editor.document, selection.get("positionLineNumber").asInt, selection.get("positionColumn").asInt)
      CaretState(editor.offsetToLogicalPosition(caret), editor.offsetToLogicalPosition(minOf(anchor, caret)), editor.offsetToLogicalPosition(maxOf(anchor, caret)))
    }
  }

  @RequiresEdt
  fun reveal(editorId: String, range: JsonObject) {
    val editor = visibleEditors.values.find { it.id == editorId }?.editor ?: throw ExtensionHostException("The editor $editorId is closed")
    val start = offset(editor.document, range.get("startLineNumber").asInt, range.get("startColumn").asInt)
    editor.scrollingModel.scrollTo(editor.offsetToLogicalPosition(start), ScrollType.MAKE_VISIBLE)
  }

  /** Returns `false` if the editor is gone or the document changed after the extension read it. */
  @RequiresEdt
  fun applyEditorEdits(editorId: String, expectedVersion: Int, edits: List<HostTextEdit>): Boolean {
    val document = visibleEditors.values.find { it.id == editorId }?.document ?: return false
    return applyEdits(listOf(HostDocumentEdit(document.uri, expectedVersion, edits)))
  }

  /** Applies all edits as one step of the undo history, or none of them. */
  @RequiresEdt
  fun applyEdits(documentEdits: List<HostDocumentEdit>): Boolean {
    val replacements = LinkedHashMap<VirtualFile, Pair<Document, List<Replacement>>>()
    for ((path, editsOfFile) in documentEdits.groupBy { it.uri.string("path") }) {
      if (path == null || editsOfFile.any { it.uri.string("scheme") != "file" }) return false
      val file = findFile(path) ?: return false
      val openDocument = openDocuments[file]
      if (openDocument != null && editsOfFile.any { it.expectedVersion != null && it.expectedVersion != openDocument.version }) return false
      val document = openDocument?.document ?: FileDocumentManager.getInstance().getDocument(file) ?: return false
      val sorted = editsOfFile.flatMap { it.edits }.map { toReplacement(document, it) }.withIndex()
        .sortedWith(compareByDescending<IndexedValue<Replacement>> { it.value.start }.thenByDescending { it.value.end }.thenByDescending { it.index })
        .map { it.value }
      if (sorted.zipWithNext().any { (later, earlier) -> earlier.end > later.start }) throw ExtensionHostException("Overlapping ranges are not allowed!")
      replacements[file] = document to sorted
    }
    if (ReadonlyStatusHandler.getInstance(project).ensureFilesWritable(replacements.keys).hasReadonlyFiles()) return false
    WriteCommandAction.runWriteCommandAction(project, CobaltVsCodeBundle.message("vscode.command.edit"), null, {
      for ((document, sorted) in replacements.values) {
        for (replacement in sorted) document.replaceString(replacement.start, replacement.end, replacement.text)
      }
    })
    return true
  }

  /** Applies the edits in their order as one step of the undo history. As in VS Code, a failure keeps the edits before it. */
  @RequiresEdt
  fun applyWorkspaceEdits(edits: List<HostEdit>): Boolean {
    var isApplied = true
    var failure: ExtensionHostException? = null
    CommandProcessor.getInstance().executeCommand(project, {
      var rest = edits
      try {
        while (isApplied && rest.isNotEmpty()) {
          val documentEdits = rest.takeWhile { it is HostDocumentEdit }.filterIsInstance<HostDocumentEdit>()
          if (documentEdits.isEmpty()) runWriteAction { applyFileEdit(rest.first() as HostFileEdit) } else isApplied = applyEdits(documentEdits)
          rest = rest.drop(documentEdits.size.coerceAtLeast(1))
        }
      }
      catch (e: ExtensionHostException) {
        failure = e
      }
      catch (e: IOException) {
        failure = ExtensionHostException(e.message ?: e.javaClass.simpleName)
      }
    }, CobaltVsCodeBundle.message("vscode.command.edit"), null)
    failure?.let { throw it }
    return isApplied
  }

  private fun applyFileEdit(edit: HostFileEdit) {
    val fileSystem = LocalFileSystem.getInstance()
    val source = edit.oldPath?.let { path ->
      fileSystem.refreshAndFindFileByNioFile(path) ?: if (edit.newPath == null && edit.ignoresMissing) return else throw ExtensionHostException("The file $path does not exist")
    }
    val newPath = edit.newPath
    if (newPath == null) {
      if (source == null) return
      if (source.isDirectory && !edit.isRecursive && source.children.isNotEmpty()) throw ExtensionHostException("The folder ${edit.oldPath} is not empty")
      source.delete(this)
      return
    }
    val existing = fileSystem.refreshAndFindFileByNioFile(newPath)?.takeIf { it != source }
    if (existing != null && !edit.overwrites) {
      if (edit.ignoresExisting) return
      throw ExtensionHostException("The file $newPath exists already")
    }
    val folder = VfsUtil.createDirectories(newPath.parent.toString().replace('\\', '/'))
    val name = newPath.fileName.toString()
    if (source == null) {
      (existing ?: folder.createChildData(this, name)).setBinaryContent(edit.contents ?: ByteArray(0))
      return
    }
    existing?.delete(this)
    if (source.parent.findChild(name) == null) source.rename(this, name)
    if (source.parent != folder) source.move(this, folder)
    if (source.name != name) source.rename(this, name)
  }

  private fun findFile(path: String): VirtualFile? =
    openDocuments.values.find { it.uri.string("path") == path }?.file
    ?: LocalFileSystem.getInstance().findFileByPath(localPath(path))

  override fun dispose() {
    (visibleEditors.values + openDocuments.values).forEach(Disposer::dispose)
    visibleEditors.clear()
    openDocuments.clear()
  }

  private class Replacement(val start: Int, val end: Int, val text: String)

  private fun toReplacement(document: Document, edit: HostTextEdit): Replacement {
    val start = offset(document, edit.startLine, edit.startColumn)
    val end = offset(document, edit.endLine, edit.endColumn)
    return Replacement(minOf(start, end), maxOf(start, end), StringUtil.convertLineSeparators(edit.text))
  }

  /** VS Code also moves a position outside the text to the nearest valid one. */
  private fun offset(document: Document, line: Int, column: Int): Int {
    if (line < 1) return 0
    if (line > document.lineCount) return document.textLength
    val lineStart = document.getLineStartOffset(line - 1)
    return (lineStart + (column - 1).coerceAtLeast(0)).coerceAtMost(document.getLineEndOffset(line - 1))
  }

  private inner class OpenDocument(val file: VirtualFile, val document: Document) : PrioritizedDocumentListener, Disposable {
    val path: String = file.path
    val uri: JsonObject = fileUri(path)
    val language: String = languageOf(file)
    var version = 1
      private set
    private val lineSeparator = FileDocumentManager.getInstance().getLineSeparator(file, project)
    private var replacedRange = JsonObject()
    private var replacedStart = 0
    private var replacedLength = 0

    init {
      document.addDocumentListener(this)
    }

    /** The caret moves after this listener, so an extension never sees a caret in a text that it does not know. */
    override fun getPriority(): Int = Int.MIN_VALUE

    override fun beforeDocumentChange(event: DocumentEvent) {
      val end = event.offset + event.oldLength
      replacedRange = range(document, event.offset, end)
      replacedStart = hostOffset(event.offset)
      replacedLength = hostOffset(end) - replacedStart
    }

    /** VS Code counts the line separators of the file, and IntelliJ counts each one as one character. */
    private fun hostOffset(offset: Int): Int = offset + document.getLineNumber(offset) * (lineSeparator.length - 1)

    override fun documentChanged(event: DocumentEvent) {
      version++
      val change = JsonObject().apply {
        add("range", replacedRange)
        addProperty("rangeOffset", replacedStart)
        addProperty("rangeLength", replacedLength)
        addProperty("text", StringUtil.convertLineSeparators(event.newFragment.toString(), lineSeparator))
      }
      val changes = JsonObject().apply {
        add("changes", jsonArray(listOf(change)))
        addProperty("eol", lineSeparator)
        addProperty("versionId", version)
        addProperty("isUndoing", false)
        addProperty("isRedoing", false)
        addProperty("isFlush", false)
      }
      notifier.notify(DOCUMENTS, "\$acceptModelChanged", uri, changes, JsonPrimitive(true))
    }

    fun toJson(): JsonObject = JsonObject().apply {
      add("uri", uri)
      addProperty("versionId", version)
      add("lines", jsonArray(document.immutableCharSequence.split('\n').map(::JsonPrimitive)))
      addProperty("EOL", lineSeparator)
      addProperty("languageId", language)
      addProperty("isDirty", FileDocumentManager.getInstance().isFileModified(file))
      addProperty("isReadonly", !document.isWritable)
      addProperty("encoding", file.charset.name().lowercase().replace("-", ""))
    }

    override fun dispose() = document.removeDocumentListener(this)
  }

  private inner class VisibleEditor(val id: String, val editor: Editor, val document: OpenDocument) : CaretListener, SelectionListener, Disposable {
    private var sentSelections = selections()

    init {
      editor.caretModel.addCaretListener(this, this)
      editor.selectionModel.addSelectionListener(this, this)
    }

    override fun caretPositionChanged(event: CaretEvent) = sendSelections()
    override fun caretAdded(event: CaretEvent) = sendSelections()
    override fun caretRemoved(event: CaretEvent) = sendSelections()
    override fun selectionChanged(event: SelectionEvent) = sendSelections()

    private fun sendSelections() {
      val selections = selections()
      if (selections == sentSelections) return
      sentSelections = selections
      val properties = JsonObject().apply {
        add("options", JsonNull.INSTANCE)
        add("selections", JsonObject().apply { add("selections", selections) })
        add("visibleRanges", JsonNull.INSTANCE)
      }
      notifier.notify(EDITORS, "\$acceptEditorPropertiesChanged", JsonPrimitive(id), properties)
    }

    /** The main caret comes first, because `TextEditor.selection` is the first one. */
    private fun selections(): JsonArray {
      val main = editor.caretModel.primaryCaret
      return jsonArray((listOf(main) + editor.caretModel.allCarets.filter { it != main }).map { caret ->
        val anchor = if (caret.hasSelection()) caret.leadSelectionOffset else caret.offset
        JsonObject().apply {
          addPosition(editor.document, anchor, "selectionStartLineNumber", "selectionStartColumn")
          addPosition(editor.document, caret.offset, "positionLineNumber", "positionColumn")
        }
      })
    }

    fun toJson(): JsonObject = JsonObject().apply {
      val settings = editor.settings
      val tabSize = settings.getTabSize(project)
      addProperty("id", id)
      add("documentUri", document.uri)
      add("options", JsonObject().apply {
        addProperty("tabSize", tabSize)
        addProperty("indentSize", tabSize)
        addProperty("originalIndentSize", "tabSize")
        addProperty("insertSpaces", !settings.isUseTabCharacter(project))
        addProperty("cursorStyle", 1)
        addProperty("lineNumbers", 1)
      })
      add("selections", sentSelections)
      add("visibleRanges", jsonArray(listOf(range(editor.document, 0, editor.document.textLength))))
      addProperty("editorPosition", 0)
    }

    override fun dispose() = Unit
  }
}

internal fun jsonArray(elements: Collection<JsonElement>): JsonArray = JsonArray(elements.size).apply { elements.forEach(::add) }

private fun range(document: Document, start: Int, end: Int): JsonObject = JsonObject().apply {
  addPosition(document, start, "startLineNumber", "startColumn")
  addPosition(document, end, "endLineNumber", "endColumn")
}

private fun JsonObject.addPosition(document: Document, offset: Int, lineKey: String, columnKey: String) {
  val line = document.getLineNumber(offset)
  addProperty(lineKey, line + 1)
  addProperty(columnKey, offset - document.getLineStartOffset(line) + 1)
}
