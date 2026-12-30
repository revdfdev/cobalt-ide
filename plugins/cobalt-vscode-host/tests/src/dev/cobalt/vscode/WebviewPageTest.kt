package dev.cobalt.vscode

import com.intellij.testFramework.junit5.TestApplication
import dev.cobalt.vscode.ui.QuickInputItem
import dev.cobalt.vscode.ui.filterItems
import dev.cobalt.vscode.ui.insertBridge
import dev.cobalt.vscode.ui.isWebviewResource
import dev.cobalt.vscode.ui.webviewResourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

private const val HOST = "https://file+.vscode-resource.vscode-cdn.net"

@TestApplication
internal class WebviewPageTest {
  @TempDir
  lateinit var folder: Path

  @Test
  fun `the bridge comes before the policy of the page`() {
    assertThat(insertBridge("<!DOCTYPE html><html><head lang=\"en\"><meta></head></html>", "B")).isEqualTo("<!DOCTYPE html><html><head lang=\"en\">B<meta></head></html>")
    assertThat(insertBridge("<!DOCTYPE html><p>", "B")).isEqualTo("<!DOCTYPE html>B<p>")
    assertThat(insertBridge("text", "B")).isEqualTo("Btext")
  }

  @Test
  fun `a page reads only the files of its folders`() {
    val root = Files.createDirectory(folder.resolve("allowed root"))
    val script = Files.writeString(root.resolve("a.js"), "1").toRealPath()
    val secret = Files.writeString(folder.resolve("secret"), "2")
    Files.createSymbolicLink(root.resolve("link"), secret)
    fun file(path: String, roots: List<Path> = listOf(root)) = webviewResourceFile(HOST + path.replace(" ", "%20"), roots)

    assertThat(file("$root/a.js?version=1")).isEqualTo(script)
    assertThat(file("$root/../secret")).isNull()
    assertThat(file("$root/%2e%2e/secret")).isNull()
    assertThat(file("$root/link")).isNull()
    assertThat(file("$root")).isNull()
    assertThat(file("$root/none")).isNull()
    assertThat(file("$root/a.js", emptyList())).isNull()
    assertThat(webviewResourceFile("https://http+.vscode-resource.vscode-cdn.net$script", listOf(root))).isNull()
  }

  @Test
  fun `only the addresses of VS Code are files`() {
    assertThat(isWebviewResource("$HOST/a.js")).isTrue()
    assertThat(isWebviewResource("https://example.com/file+.vscode-resource.vscode-cdn.net")).isFalse()
    assertThat(isWebviewResource("http://127.0.0.1:8000/a")).isFalse()
  }

  @Test
  fun `a pick list finds each word in any text`() {
    fun item(handle: Int, label: String, detail: String = "", isAlwaysShown: Boolean = false) = QuickInputItem(handle, label, "", detail, false, isAlwaysShown, "Group")
    val items = listOf(item(0, "Open file"), item(1, "Close", "the open file"), item(2, "Other"), item(3, "Create", isAlwaysShown = true))

    assertThat(filterItems(items, "FILE open").map { it.handle }).containsExactly(0, 1, 3)
    assertThat(filterItems(items, " ")).isEqualTo(items)
    assertThat(filterItems(items, "file").map { it.separator }).containsOnlyNulls()
  }
}
