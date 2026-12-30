package dev.cobalt.debug

import com.intellij.testFramework.junit5.TestApplication
import com.intellij.testFramework.junit5.fixture.projectFixture
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

@TestApplication
internal class DapLaunchSpecsTest {
  @TempDir
  lateinit var folder: Path

  private val projectFixture = projectFixture()

  @BeforeEach
  fun setPaths() {
    CobaltDebugSettings.getInstance().loadState(CobaltDebugSettings.Paths().apply {
      delvePath = "test-dlv"
      lldbDapPath = "test-lldb"
      gdbPath = "test-gdb"
      nodePath = "test-node"
      jsDebugServerPath = "server.js"
    })
  }

  @AfterEach
  fun resetPaths() = CobaltDebugSettings.getInstance().loadState(CobaltDebugSettings.Paths())

  private fun spec(kind: DebugAdapterKind, change: CobaltDebugOptions.() -> Unit): DapLaunchSpec =
    DapLaunchSpecs.create(projectFixture.get(), CobaltDebugOptions().apply {
      adapter = kind
      workingDirectory = folder.toString()
      change()
    }, "session")

  @Test
  fun `Go gets the mode, the arguments and the absolute program`() {
    val spec = spec(DebugAdapterKind.DELVE) {
      goMode = GoMode.TEST
      program = "pkg"
      programArguments = "-run \"Test One\""
      environment = mutableMapOf("A" to "b")
    }
    assertThat(spec.adapterCommand).containsExactly("test-dlv", "dap")
    assertThat(spec.arguments).containsEntry("mode", "test").containsEntry("program", folder.resolve("pkg").toString())
      .containsEntry("args", listOf("-run", "Test One")).containsEntry("env", mapOf("A" to "b"))
  }

  @Test
  fun `LLDB and GDB get the program and their own names for the start stop`() {
    val lldb = spec(DebugAdapterKind.LLDB) { program = "app"; stopOnEntry = true; environment = mutableMapOf("A" to "b") }
    assertThat(lldb.arguments).containsEntry("stopOnEntry", true).containsEntry("env", listOf("A=b"))
    val gdb = spec(DebugAdapterKind.GDB) { program = "app"; stopOnEntry = true }
    assertThat(gdb.adapterCommand).containsExactly("test-gdb", "--interpreter=dap")
    assertThat(gdb.arguments).containsEntry("stopAtBeginningOfMainSubprogram", true)
  }

  @Test
  fun `attach sends the process or the port`() {
    val go = spec(DebugAdapterKind.DELVE) { request = DebugRequest.ATTACH; processId = 42 }
    assertThat(go.arguments).containsEntry("mode", "local").containsEntry("processId", 42)
    val gdb = spec(DebugAdapterKind.GDB) { request = DebugRequest.ATTACH; processId = 42 }
    assertThat(gdb.arguments).containsEntry("pid", 42).doesNotContainKey("program")
  }

  @Test
  fun `reads a text that arrives as JSON`() {
    assertThat(jsonString("plain")).isEqualTo("plain")
    assertThat(jsonString(StringBuilder("\"a\\\"b\\u0041\\n\""))).isEqualTo("a\"bA\n")
    assertThat(jsonString(12)).isNull()
  }
}
