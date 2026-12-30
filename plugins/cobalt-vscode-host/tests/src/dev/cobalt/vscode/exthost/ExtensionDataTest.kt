package dev.cobalt.vscode.exthost

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

private const val WORKSPACE = "/home/somebody/project"
/** The first Cobalt host named the folder like this: the first 16 digits of the SHA-256 of the path. */
private const val WORKSPACE_FOLDER = "16c089c90995462c"

internal class ExtensionDataTest {
  @TempDir
  lateinit var folder: Path

  private val opened = mutableListOf<ExtensionData>()
  private val storage: Path get() = folder.resolve("storage/cobalt.sample")

  private class Window : HostNotifier {
    val calls = mutableListOf<Pair<String, List<JsonElement>>>()
    override fun notify(proxy: String, method: String, vararg arguments: JsonElement) {
      calls.add("$proxy.$method" to arguments.toList())
    }
  }

  private fun open(window: Window = Window()): ExtensionData {
    val extension = Files.createDirectories(folder.resolve("extension"))
    Files.writeString(extension.resolve("package.json"), """{"name": "sample", "publisher": "cobalt", "main": "main.js",
      "contributes": {"configuration": {"properties": {"sample.color": {"type": "string", "default": "red"}, "sample.size": {"type": "number"}}}}}""")
    return ExtensionData(ExtensionDescription.read(extension)!!, ExtensionData.Folder(folder.resolve("storage"), WORKSPACE), window).also {
      it.open()
      opened.add(it)
    }
  }

  private fun ExtensionData.call(name: String, vararg arguments: Any?): RpcValue? = runBlocking {
    val values = arguments.map { argument ->
      RpcValue.Json(when (argument) {
        is JsonElement -> argument
        is Boolean -> JsonPrimitive(argument)
        is Number -> JsonPrimitive(argument)
        else -> JsonPrimitive(argument.toString())
      })
    }
    handle(HostCall(name.substringBefore('.'), name.substringAfter('.'), values))
  }

  private fun write(file: Path, text: String) {
    Files.createDirectories(file.parent)
    Files.writeString(file, text)
  }

  @AfterEach
  fun close() = opened.forEach(ExtensionData::close)

  @Test
  fun `keeps the data of the first Cobalt host`() {
    write(storage.resolve("state.json"), """{"token": 7}""")
    write(storage.resolve("workspaces/$WORKSPACE_FOLDER/state.json"), """{"chat": "last"}""")
    write(storage.resolve("settings.json"), """{"sample.color": "blue"}""")
    write(storage.resolve("global/notes.txt"), "mine")
    val data = open()

    assertThat(data.call("MainThreadStorage.\$initializeExtensionStorage", true, "cobalt.sample").json().asString).isEqualTo("""{"token":7}""")
    assertThat(data.call("MainThreadStorage.\$initializeExtensionStorage", false, "cobalt.sample").json().asString).isEqualTo("""{"chat":"last"}""")
    assertThat(data.setting("sample.color")).isEqualTo(JsonPrimitive("blue"))
    assertThat(data.setting("sample.size")).isEqualTo(JsonPrimitive(0))
    assertThat(data.globalStorageHome.resolve("cobalt.sample/notes.txt")).hasContent("mine")
  }

  @Test
  fun `another window gets the new global state and settings`() {
    val otherWindow = Window()
    val data = open()
    val otherData = open(otherWindow)
    data.call("MainThreadStorage.\$setValue", true, "cobalt.sample", JsonParser.parseString("""{"a": 1}"""))
    data.call("MainThreadConfiguration.\$updateConfigurationOption", 1, "sample.color", "green")

    assertThat(otherWindow.calls.map { it.first }).containsExactly("ExtHostStorage.\$acceptValue", "ExtHostConfiguration.\$acceptConfigurationChanged")
    assertThat(otherWindow.calls.first().second.last().asString).isEqualTo("""{"a":1}""")
    assertThat(otherData.setting("sample.color")).isEqualTo(JsonPrimitive("green"))
    data.call("MainThreadConfiguration.\$removeConfigurationOption", 1, "sample.color")
    assertThat(otherData.setting("sample.color")).isEqualTo(JsonPrimitive("red"))
  }

  @Test
  fun `the user changes a setting in the file`() {
    val window = Window()
    val data = open(window)
    val file = data.createSettingsFile()
    ExtensionData.fileSaved(file)
    assertThat(window.calls).isEmpty()

    Files.writeString(file, """{"sample.color": "black"}""")
    ExtensionData.fileSaved(file)
    val change = window.calls.single().second[1] as JsonObject
    assertThat(change.getAsJsonArray("keys").map { it.asString }).containsExactly("sample.color")
    assertThat(data.setting("sample.color")).isEqualTo(JsonPrimitive("black"))
  }

  @Test
  fun `a damaged file does not stop the extension and stays for the user`() {
    write(storage.resolve("state.json"), """{"token": """)
    val data = open()
    assertThat(data.call("MainThreadStorage.\$initializeExtensionStorage", true, "cobalt.sample")).isEqualTo(RpcValue.Undefined)
    assertThat(storage.resolve("state.json.damaged")).hasContent("""{"token": """)
  }

  @Test
  fun `keeps the state of a page`() {
    open().setWebviewState("view", """{"scroll":5}""")
    assertThat(open().webviewState("view")).isEqualTo("""{"scroll":5}""")
    assertThat(open().webviewState("other")).isNull()
  }

  @Test
  fun `a call for another part does not wait, so the calls keep their order`() = runBlocking {
    val data = open()
    val call = async(start = CoroutineStart.UNDISPATCHED) { data.handle(HostCall("MainThreadQuickOpen", "\$show", emptyList())) }
    assertThat(call.isCompleted).isTrue()
    assertThat(call.await()).isNull()
  }
}
