package dev.cobalt.vscode.openvsx

import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.util.text.StringUtil
import com.intellij.util.TimeoutUtil
import com.intellij.util.io.HttpRequests
import com.intellij.util.io.RequestBuilder
import dev.cobalt.vscode.CobaltVsCodeBundle
import java.io.IOException
import java.net.HttpURLConnection
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption

private val LOG = logger<OpenVsxClient>()
private const val READ_TIMEOUT_MS = 15_000
private const val RETRY_DELAY_MS = 1_000L
private const val MAX_PAUSE_MS = 5 * 60 * 1_000L
private const val MAX_ATTEMPTS_WITHOUT_DATA = 5
private const val FIRST_SERVER_ERROR = 500
private const val UNKNOWN_SIZE = -1L

/**
 * Downloads [url] to [file]. The server can pause in the middle of a large package.
 * Then this function connects again and continues from the same byte. It fails when no new byte arrives for [maxPauseMs].
 * When the server sends nothing at all, it fails after a few attempts.
 */
internal fun downloadWithResume(
  url: String,
  file: Path,
  indicator: ProgressIndicator,
  readTimeoutMs: Int = READ_TIMEOUT_MS,
  retryDelayMs: Long = RETRY_DELAY_MS,
  maxPauseMs: Long = MAX_PAUSE_MS,
  open: (String) -> RequestBuilder,
) {
  var start = 0L
  var largestSize = 0L
  var lastProgress = System.nanoTime()
  var attempts = 0
  while (true) {
    indicator.checkCanceled()
    val failure = try {
      val totalSize = downloadPart(open(url).readTimeout(readTimeoutMs), file, start, indicator)
      val size = Files.size(file)
      if (totalSize == UNKNOWN_SIZE || size == totalSize) return
      IOException(CobaltVsCodeBundle.message("vscode.error.incomplete", StringUtil.formatFileSize(size), StringUtil.formatFileSize(totalSize)))
    }
    catch (e: HttpRequests.HttpStatusException) {
      if (e.statusCode < FIRST_SERVER_ERROR) throw e
      e
    }
    catch (e: IOException) {
      e
    }
    val size = if (Files.exists(file)) Files.size(file) else 0
    attempts++
    if (size > largestSize) {
      largestSize = size
      lastProgress = System.nanoTime()
    }
    val isFailed = if (largestSize == 0L) attempts == MAX_ATTEMPTS_WITHOUT_DATA else TimeoutUtil.getDurationMillis(lastProgress) >= maxPauseMs
    if (isFailed) throw failure
    LOG.info("The download of $url stopped at byte $size: ${failure.message}")
    start = size
    indicator.text2 = CobaltVsCodeBundle.message("vscode.progress.reconnect", StringUtil.formatFileSize(size))
    TimeoutUtil.sleep(retryDelayMs)
  }
}

/** Returns the size of the complete file, or [UNKNOWN_SIZE]. */
private fun downloadPart(builder: RequestBuilder, file: Path, start: Long, indicator: ProgressIndicator): Long =
  builder
    .gzip(false)
    .tuner { connection -> if (start > 0) connection.setRequestProperty("Range", "bytes=$start-") }
    .connect { request ->
      // A server that does not know ranges sends the complete file again.
      val isContinued = start > 0 && (request.connection as HttpURLConnection).responseCode == HttpURLConnection.HTTP_PARTIAL
      var size = if (isContinued) start else 0L
      val partSize = request.connection.contentLengthLong
      val totalSize = if (partSize < 0) UNKNOWN_SIZE else size + partSize
      indicator.isIndeterminate = totalSize <= 0
      val openMode = if (isContinued) StandardOpenOption.APPEND else StandardOpenOption.TRUNCATE_EXISTING
      Files.newOutputStream(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE, openMode).use { output ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
          indicator.checkCanceled()
          val count = request.inputStream.read(buffer)
          if (count < 0) break
          output.write(buffer, 0, count)
          size += count
          if (totalSize > 0) {
            indicator.fraction = (size.toDouble() / totalSize).coerceAtMost(1.0)
            indicator.text2 = CobaltVsCodeBundle.message("vscode.progress.size", StringUtil.formatFileSize(size), StringUtil.formatFileSize(totalSize))
          }
        }
      }
      totalSize
    }
