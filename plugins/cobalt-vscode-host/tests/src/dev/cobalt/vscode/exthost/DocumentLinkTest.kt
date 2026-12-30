package dev.cobalt.vscode.exthost

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.intellij.openapi.application.EDT
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.command.undo.UndoManager
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.TextEditor
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.testFramework.junit5.TestApplication
import com.intellij.testFramework.junit5.fixture.projectFixture
import com.intellij.testFramework.junit5.fixture.tempPathFixture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.nio.file.Files

@TestApplication
internal class DocumentLinkTest {
  private val projectFixture = projectFixture(openAfterCreation = true)
  private val folderFixture = tempPathFixture()
  private val sent = mutableListOf<Pair<String, List<JsonElement>>>()

  private fun withDocument(text: String, test: (DocumentLink, Document, JsonObject) -> Unit) = runBlocking {
    val path = Files.writeString(folderFixture.get().resolve("note.txt"), text)
    withContext(Dispatchers.EDT) {
      val project = projectFixture.get()
      val file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(path)!!
      val link = DocumentLink(project, { _, method, arguments -> sent.add(method to arguments.toList()) }) { "plaintext" }
      try {
        FileEditorManager.getInstance(project).openFile(file, true)
        link.start()
        test(link, FileDocumentManager.getInstance().getDocument(file)!!, fileUri(file.path))
      }
      finally {
        Disposer.dispose(link)
        FileEditorManager.getInstance(project).closeFile(file)
      }
    }
  }

  private fun calls(method: String) = sent.filter { it.first == method }.map { it.second }

  @Test
  fun `the host gets the open document and later its changes in the coordinates before the change`() = withDocument("one\r\ntwo\r\n") { _, document, uri ->
    val added = calls("\$acceptDocumentsAndEditorsDelta").first().single().asJsonObject.getAsJsonArray("addedDocuments").single().asJsonObject
    assertThat(added.get("uri")).isEqualTo(uri)
    assertThat(added.get("lines").toString()).isEqualTo("""["one","two",""]""")
    assertThat(added.get("EOL").asString).isEqualTo("\r\n")

    WriteCommandAction.runWriteCommandAction(projectFixture.get()) { document.replaceString(5, 7, "a\nb") }

    val change = calls("\$acceptModelChanged").single()[1].asJsonObject
    assertThat(change.get("versionId").asInt).isEqualTo(2)
    assertThat(change.getAsJsonArray("changes").toString()).isEqualTo(
      """[{"range":{"startLineNumber":2,"startColumn":2,"endLineNumber":2,"endColumn":4},"rangeOffset":6,"rangeLength":2,"text":"a\r\nb"}]""")
  }

  @Test
  fun `edits of one command use the positions before the command and undo together`() = withDocument("one two") { link, document, uri ->
    val edits = listOf(HostTextEdit(1, 1, 1, 4, "first"), HostTextEdit(1, 5, 1, 8, "second"), HostTextEdit(1, 8, 1, 8, "!"), HostTextEdit(1, 8, 1, 8, "?"))
    assertThat(link.applyEdits(listOf(HostDocumentEdit(uri, 1, edits)))).isTrue()
    assertThat(document.text).isEqualTo("first second!?")

    val editor = FileEditorManager.getInstance(projectFixture.get()).selectedEditors.filterIsInstance<TextEditor>().single()
    UndoManager.getInstance(projectFixture.get()).undo(editor)
    assertThat(document.text).isEqualTo("one two")
  }

  @Test
  fun `the file on the disk is complete when the host hears about a save`() = withDocument("one") { link, _, uri ->
    link.applyEdits(listOf(HostDocumentEdit(uri, 1, listOf(HostTextEdit(1, 1, 1, 4, "saved")))))
    assertThat(link.saveDocument(uri)).isTrue()
    assertThat(folderFixture.get().resolve("note.txt")).hasContent("saved")
    assertThat(calls("\$acceptModelSaved")).containsExactly(listOf(uri))
  }

  @Test
  fun `an edit for an older text is refused`() = withDocument("one") { link, document, uri ->
    WriteCommandAction.runWriteCommandAction(projectFixture.get()) { document.insertString(0, "x") }
    assertThat(link.applyEdits(listOf(HostDocumentEdit(uri, 1, listOf(HostTextEdit(1, 1, 1, 2, "y")))))).isFalse()
    assertThat(document.text).isEqualTo("xone")
  }

  @Test
  fun `overlapping edits are an error and change nothing`() = withDocument("one two") { link, document, uri ->
    val edits = listOf(HostTextEdit(1, 1, 1, 5, "a"), HostTextEdit(1, 3, 1, 8, "b"))
    assertThatThrownBy { link.applyEdits(listOf(HostDocumentEdit(uri, 1, edits))) }.isInstanceOf(ExtensionHostException::class.java)
    assertThat(document.text).isEqualTo("one two")
  }

  @Test
  fun `a position outside the text moves to the nearest valid one`() = withDocument("one\ntwo") { link, document, uri ->
    assertThat(link.applyEdits(listOf(HostDocumentEdit(uri, null, listOf(HostTextEdit(1, 99, 1, 99, "!"), HostTextEdit(99, 1, 99, 1, "?")))))).isTrue()
    assertThat(document.text).isEqualTo("one!\ntwo?")
  }

  @Test
  fun `creates, moves and deletes files as one step`() = withDocument("one") { link, _, uri ->
    val folder = folderFixture.get()
    val first = folder.resolve("first.txt")
    val moved = folder.resolve("sub/note.txt")
    val edits = listOf(
      HostFileEdit(oldPath = null, newPath = first, contents = "text".toByteArray()),
      HostDocumentEdit(fileUri(first), null, listOf(HostTextEdit(1, 1, 1, 1, "new "))),
      HostFileEdit(oldPath = first, newPath = moved),
      HostDocumentEdit(uri, null, listOf(HostTextEdit(1, 1, 1, 4, "two"))),
    )
    assertThat(link.applyWorkspaceEdits(edits)).isTrue()
    FileDocumentManager.getInstance().saveAllDocuments()
    finishWrites()
    assertThat(first).doesNotExist()
    assertThat(moved).hasContent("new text")

    assertThatThrownBy { link.applyWorkspaceEdits(listOf(HostFileEdit(oldPath = moved.parent, newPath = null))) }.hasMessageContaining("not empty")
    assertThat(link.applyWorkspaceEdits(listOf(HostFileEdit(oldPath = moved.parent, newPath = null, isRecursive = true)))).isTrue()
    assertThat(moved.parent).doesNotExist()
  }

  @Test
  fun `a file edit keeps an existing file unless the extension overwrites it`() = withDocument("one") { link, _, _ ->
    val note = folderFixture.get().resolve("note.txt")
    val missing = folderFixture.get().resolve("missing.txt")
    assertThatThrownBy { link.applyWorkspaceEdits(listOf(HostFileEdit(oldPath = null, newPath = note))) }.hasMessageContaining("exists already")
    assertThat(link.applyWorkspaceEdits(listOf(HostFileEdit(oldPath = null, newPath = note, ignoresExisting = true)))).isTrue()
    assertThat(note).hasContent("one")
    assertThatThrownBy { link.applyWorkspaceEdits(listOf(HostFileEdit(oldPath = missing, newPath = null))) }.hasMessageContaining("does not exist")
    assertThat(link.applyWorkspaceEdits(listOf(HostFileEdit(oldPath = missing, newPath = null, ignoresMissing = true)))).isTrue()

    assertThat(link.applyWorkspaceEdits(listOf(HostFileEdit(oldPath = null, newPath = note, contents = "two".toByteArray(), overwrites = true)))).isTrue()
    assertThat(note).hasContent("two")
  }

  @Test
  fun `a renamed file is a new document for the host`() = withDocument("one") { link, _, uri ->
    val renamed = folderFixture.get().resolve("renamed.txt")
    sent.clear()
    assertThat(link.applyWorkspaceEdits(listOf(HostFileEdit(oldPath = folderFixture.get().resolve("note.txt"), newPath = renamed)))).isTrue()

    val delta = calls("\$acceptDocumentsAndEditorsDelta").first().single().asJsonObject
    assertThat(delta.getAsJsonArray("removedDocuments").single()).isEqualTo(uri)
    assertThat(delta.getAsJsonArray("addedDocuments").single().asJsonObject.get("uri")).isEqualTo(fileUri(renamed))
    assertThat(delta.has("newActiveEditor")).isTrue()
  }
}
