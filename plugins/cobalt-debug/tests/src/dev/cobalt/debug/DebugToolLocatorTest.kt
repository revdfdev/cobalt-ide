package dev.cobalt.debug

import com.intellij.testFramework.junit5.TestApplication
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.DisabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

@TestApplication
internal class DebugToolLocatorTest {
  @TempDir
  lateinit var folder: Path

  private fun script(name: String, text: String): String {
    val file = Files.writeString(folder.resolve(name), "#!/bin/sh\n$text\n")
    file.toFile().setExecutable(true)
    return file.toString()
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  fun `finds the real Node behind a version manager`() {
    val real = script("real-node", "")
    val starter = script("node", "[ \"\$1 \$2\" = \"-p process.execPath\" ] && [ \"\$PWD\" = \"$folder\" ] && echo '$real'")
    assertThat(DebugToolLocator.realNode(starter, folder.toString())).isEqualTo(real)
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  fun `keeps the found Node when it does not answer`() {
    val broken = script("node", "exit 1")
    assertThat(DebugToolLocator.realNode(broken, folder.toString())).isEqualTo(broken)
  }

  private fun rustc(name: String, vararg files: String): String {
    val sysroot = folder.resolve("$name-sysroot")
    val etc = Files.createDirectories(sysroot.resolve("lib/rustlib/etc"))
    files.forEach { Files.createFile(etc.resolve(it)) }
    return script(name, "echo '$sysroot'")
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  fun `takes the Rust formatters from the first toolchain that has them`() {
    val system = rustc("system", "rust_types.py")
    val rustup = rustc("rustup", "lldb_lookup.py", "lldb_commands")
    val commands = DebugToolLocator.rustFormatterCommands(listOf(system, rustup))
    assertThat(commands).hasSize(2).allMatch { it.contains("rustup-sysroot") }
    assertThat(DebugToolLocator.rustFormatterCommands(listOf(system))).isEmpty()
  }

  @Test
  fun `a path in the settings wins over the PATH`() {
    val paths = CobaltDebugSettings.Paths().apply { gdbPath = " /opt/gdb " }
    assertThat(DebugToolLocator.gdb(paths)).isEqualTo("/opt/gdb")
  }
}
