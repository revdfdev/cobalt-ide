package dev.cobalt.vscode.exthost

import com.intellij.testFramework.junit5.TestApplication
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.net.InetAddress
import java.net.Socket
import java.nio.channels.ClosedChannelException
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit

@TestApplication
internal class HostChannelTest {
  private fun connect(environment: Map<String, String>, token: String): Socket =
    Socket(InetAddress.getLoopbackAddress(), environment.getValue("COBALT_HOST_PORT").toInt()).apply { getOutputStream().write(token.toByteArray()) }

  @Test
  fun `only a program with the token gets in`() {
    HostChannel().use { channel ->
      val environment = channel.environment(Path.of("bootstrap.js"))
      val token = environment.getValue("COBALT_HOST_TOKEN")
      val accepted = CompletableFuture.supplyAsync(channel::accept)
      connect(environment, "x".repeat(token.length)).use { assertThat(it.getInputStream().read()).isEqualTo(-1) }
      assertThat(accepted.isDone).isFalse()

      connect(environment, token + "A").use {
        accepted.get(10, TimeUnit.SECONDS).use { host -> assertThat(host.socket().getInputStream().read()).isEqualTo('A'.code) }
      }
    }
  }

  @Test
  fun `the wait ends when the program ends early`() {
    val channel = HostChannel()
    val accepted = CompletableFuture.supplyAsync(channel::accept)
    channel.close()
    assertThatThrownBy { accepted.get(10, TimeUnit.SECONDS) }.isInstanceOf(ExecutionException::class.java).hasCauseInstanceOf(ClosedChannelException::class.java)
  }
}
