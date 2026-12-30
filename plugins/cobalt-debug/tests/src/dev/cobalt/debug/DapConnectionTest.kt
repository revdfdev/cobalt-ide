package dev.cobalt.debug

import com.intellij.execution.ExecutionException
import com.intellij.testFramework.junit5.TestApplication
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.eclipse.lsp4j.debug.services.IDebugProtocolClient
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.DisabledOnOs
import org.junit.jupiter.api.condition.OS
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@TestApplication
internal class DapConnectionTest {
  @TempDir
  lateinit var folder: Path

  private val client = object : IDebugProtocolClient {}

  private fun start(transport: DapTransport, vararg command: String): DapConnection =
    DapConnection.start(DapLaunchSpec(DebugAdapterKind.DELVE, command.toList(), transport, DebugRequest.LAUNCH, emptyMap(), folder.toString()), client) { _, _ -> }

  @Test
  fun `sends the token before the first message`() {
    FakeDebugAdapter().use { adapter ->
      val connection = start(DapTransport.Existing(adapter.endpoint))
      assertThat(adapter.receivedToken.get(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)).isEqualTo("secret")
      val closed = CountDownLatch(1)
      connection.whenClosed { closed.countDown() }
      adapter.disconnectClient()
      assertThat(closed.await(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue()
      connection.close()
    }
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  fun `names the exit code of a debugger that does not connect`() {
    assertThatThrownBy { start(DapTransport.Dial, "sh", "-c", "exit 3") }
      .isInstanceOf(ExecutionException::class.java)
      .hasMessage(CobaltDebugBundle.message("adapter.exited", 3))
  }

  @Test
  @DisabledOnOs(OS.WINDOWS)
  fun `stops the debugger when the connection closes`() {
    val name = folder.fileName.toString()
    val connection = start(DapTransport.Stdio, "sh", "-c", "exec sleep 600", name)
    val process = ProcessHandle.current().children().filter { it.info().commandLine().orElse("").contains("sleep 600") }.findFirst().orElseThrow()
    connection.close()
    assertThat(process.onExit().get(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS).isAlive).isFalse()
  }
}
