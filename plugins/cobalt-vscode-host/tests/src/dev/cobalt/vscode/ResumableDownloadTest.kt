package dev.cobalt.vscode

import com.intellij.openapi.progress.EmptyProgressIndicator
import com.intellij.testFramework.junit5.TestApplication
import com.intellij.util.io.HttpRequests
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import dev.cobalt.vscode.openvsx.downloadWithResume
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.IOException
import java.net.InetSocketAddress
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.random.Random

@TestApplication
internal class ResumableDownloadTest {
  @TempDir
  lateinit var folder: Path

  private val content = Random(1).nextBytes(300_000)
  private val ranges = CopyOnWriteArrayList<String?>()
  private val testEnded = CountDownLatch(1)
  private val executor = Executors.newCachedThreadPool()
  private var server: HttpServer? = null

  @AfterEach
  fun stopServer() {
    testEnded.countDown()
    server?.stop(0)
    executor.shutdownNow()
  }

  private fun download(maxPauseMs: Long = 60_000, answer: (HttpExchange, Int) -> Unit): ByteArray {
    val newServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    server = newServer
    newServer.executor = executor
    newServer.createContext("/") { exchange ->
      ranges += exchange.requestHeaders.getFirst("Range")
      exchange.use { answer(it, ranges.size) }
    }
    newServer.start()
    val file = folder.resolve("package.vsix")
    downloadWithResume("http://127.0.0.1:${newServer.address.port}/", file, EmptyProgressIndicator(), readTimeoutMs = 300, retryDelayMs = 1, maxPauseMs, HttpRequests::request)
    return Files.readAllBytes(file)
  }

  private fun HttpExchange.send(start: Int, end: Int = content.size) {
    if (start > 0) responseHeaders.add("Content-Range", "bytes $start-${content.size - 1}/${content.size}")
    sendResponseHeaders(if (start > 0) 206 else 200, (content.size - start).toLong())
    responseBody.write(content, start, end - start)
    responseBody.flush()
  }

  private fun rangeStart(): Int = checkNotNull(ranges.last()).removePrefix("bytes=").removeSuffix("-").toInt()

  @Test
  fun `continues from the same byte after the server pauses`() {
    val bytes = download { exchange, number ->
      if (number == 1) {
        exchange.send(0, 100_000)
        testEnded.await()
      }
      else exchange.send(rangeStart())
    }
    assertThat(bytes).isEqualTo(content)
    assertThat(ranges).containsExactly(null, "bytes=100000-")
  }

  @Test
  fun `continues after a long pause of the server`() {
    val bytes = download { exchange, number ->
      when {
        number == 1 -> exchange.send(0, 100_000)
        number < 9 -> testEnded.await()
        else -> exchange.send(rangeStart())
      }
    }
    assertThat(bytes).isEqualTo(content)
  }

  @Test
  fun `starts again when the server ignores the range`() {
    val bytes = download { exchange, number ->
      if (number == 1) {
        exchange.send(0, 100_000)
        testEnded.await()
      }
      else exchange.send(0)
    }
    assertThat(bytes).isEqualTo(content)
  }

  @Test
  fun `stops with an error when the pause is too long`() {
    assertThatThrownBy {
      download(maxPauseMs = 1_000) { exchange, number -> if (number == 1) exchange.send(0, 100_000) else testEnded.await() }
    }.isInstanceOf(IOException::class.java)
    assertThat(ranges.size).isBetween(3, 10)
  }

  @Test
  fun `stops with an error when the server sends no data`() {
    assertThatThrownBy {
      download { exchange, _ ->
        exchange.sendResponseHeaders(200, content.size.toLong())
        testEnded.await()
      }
    }.isInstanceOf(IOException::class.java)
    assertThat(ranges.size).isBetween(2, 10)
  }

  @Test
  fun `does not repeat a request that the server refuses`() {
    assertThatThrownBy { download { exchange, _ -> exchange.sendResponseHeaders(404, -1) } }
      .isInstanceOf(HttpRequests.HttpStatusException::class.java)
    assertThat(ranges).hasSize(1)
  }
}
