package dev.cobalt.vscode

import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.testFramework.junit5.TestApplication
import dev.cobalt.vscode.store.VsCodeExtensionStore
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@TestApplication
internal class VsixPlatformTest {
  @TempDir
  lateinit var folder: Path

  private val extensions: Path get() = folder.resolve("extensions")

  private fun install(targetPlatform: String?, version: String = "1.0.0", platform: String? = "linux-x64", beforeReplace: (String) -> Unit = {}) =
    VsCodeExtensionStore.installVsix(vsix(targetPlatform, version), EmptyProgressIndicator(), extensions, platform, beforeReplace)

  private fun vsix(targetPlatform: String?, version: String): Path {
    val file = Files.createTempFile(folder, "package", ".vsix")
    val attribute = targetPlatform?.let { """ TargetPlatform="$it"""" }.orEmpty()
    ZipOutputStream(Files.newOutputStream(file)).use { zip ->
      zip.putNextEntry(ZipEntry("extension.vsixmanifest"))
      zip.write("""<?xml version="1.0"?><PackageManifest xmlns="http://schemas.microsoft.com/developer/vsx-schema/2011"><Metadata><Identity Id="sample" Version="$version" Publisher="cobalt"$attribute/></Metadata></PackageManifest>""".toByteArray())
      zip.putNextEntry(ZipEntry("extension/package.json"))
      zip.write("""{"name": "sample", "publisher": "cobalt", "version": "$version", "main": "main.js"}""".toByteArray())
    }
    return file
  }

  @Test
  fun `refuses a package for another system and names both systems`() {
    assertThatThrownBy { install("darwin-arm64") }
      .hasMessageContaining("darwin-arm64")
      .hasMessageContaining("linux-x64")
    assertThat(VsCodeExtensionStore.listInstalled(extensions)).isEmpty()
  }

  @Test
  fun `a refused package keeps the installed version`() {
    install("linux-x64")
    val replaced = mutableListOf<String>()
    assertThatThrownBy { install("win32-x64", "2.0.0") { replaced += it } }.hasMessageContaining("win32-x64")
    assertThat(VsCodeExtensionStore.listInstalled(extensions).map { it.version }).containsExactly("1.0.0")
    assertThat(replaced).isEmpty()
  }

  @Test
  fun `installs a package for this system, for all systems, and without a system`() {
    for ((index, targetPlatform) in listOf("linux-x64", "universal", "undefined", "", null).withIndex()) {
      assertThat(install(targetPlatform, "1.0.$index").version).isEqualTo("1.0.$index")
    }
  }

  @Test
  fun `installs a package when this system has no platform name`() {
    assertThat(install("darwin-arm64", platform = null).id).isEqualTo("cobalt.sample")
  }

  @Test
  fun `tells the extension ID before it replaces the files`() {
    install("linux-x64")
    var versionBefore: String? = null
    install("linux-x64", "2.0.0") { id ->
      versionBefore = VsCodeExtensionStore.listInstalled(extensions).single { it.id == id }.version
    }
    assertThat(versionBefore).isEqualTo("1.0.0")
    assertThat(VsCodeExtensionStore.listInstalled(extensions).single().version).isEqualTo("2.0.0")
  }
}
