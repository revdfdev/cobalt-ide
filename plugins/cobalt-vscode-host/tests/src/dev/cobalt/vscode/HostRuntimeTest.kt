package dev.cobalt.vscode

import com.intellij.openapi.progress.EmptyProgressIndicator
import dev.cobalt.vscode.host.unpackTarGz
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

internal class HostRuntimeTest {
  @TempDir
  lateinit var folder: Path

  private fun unpack(vararg entries: TarArchiveEntry): Path {
    val archive = folder.resolve("host.tar.gz")
    TarArchiveOutputStream(GzipCompressorOutputStream(Files.newOutputStream(archive))).use { output ->
      for (entry in entries) {
        output.putArchiveEntry(entry)
        if (entry.isFile) output.write("text".toByteArray())
        output.closeArchiveEntry()
      }
    }
    return Files.createDirectory(folder.resolve("target")).also { unpackTarGz(archive, it, EmptyProgressIndicator()) }
  }

  private fun file(name: String, mode: Int = TarArchiveEntry.DEFAULT_FILE_MODE) = TarArchiveEntry(name, true).apply {
    size = 4
    this.mode = mode
  }

  @Test
  fun `unpacks files and keeps the programs executable`() {
    val target = unpack(TarArchiveEntry("./out/"), file("./out/main.js"), file("./node", 0b111_101_101))
    assertThat(target.resolve("out/main.js")).hasContent("text")
    assertThat(Files.isExecutable(target.resolve("node"))).isTrue()
    assertThat(Files.isExecutable(target.resolve("out/main.js"))).isFalse()
  }

  @Test
  fun `refuses a file outside the folder and a link`() {
    assertThatThrownBy { unpack(file("../outside")) }.hasMessageContaining("outside")
    assertThat(folder.resolve("outside")).doesNotExist()
    Files.delete(folder.resolve("target"))
    assertThatThrownBy { unpack(TarArchiveEntry("link", TarConstants.LF_SYMLINK).apply { linkName = "/etc" }) }.hasMessageContaining("link")
  }
}
