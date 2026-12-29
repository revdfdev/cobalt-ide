package dev.cobalt.db.client

import dev.cobalt.db.model.CONNECT_TIMEOUT_MS
import dev.cobalt.db.model.DbClient
import dev.cobalt.db.model.DbConnectionConfig
import dev.cobalt.db.model.DbQueryResult
import dev.cobalt.db.model.MAX_RESULT_ROWS
import dev.cobalt.db.model.READ_TIMEOUT_MS
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration

/**
 * Pure-Kotlin ClickHouse HTTP/HTTPS client using the JDK HttpClient.
 * Auth uses X-ClickHouse-User and X-ClickHouse-Key headers.
 */
class ClickHouseHttpClient : DbClient {
  private val httpClient: HttpClient = HttpClient.newBuilder()
    .connectTimeout(Duration.ofMillis(CONNECT_TIMEOUT_MS.toLong()))
    .build()

  override fun listItems(config: DbConnectionConfig, password: String): List<String> {
    val result = execute(config, password, "SHOW TABLES")
    return result.rows.mapNotNull { it.firstOrNull()?.takeIf(String::isNotBlank) }
  }

  override fun defaultQueryForItem(config: DbConnectionConfig, item: String): String {
    val escaped = item.replace("`", "``")
    return "SELECT * FROM `$escaped` LIMIT 100"
  }

  override fun execute(config: DbConnectionConfig, password: String, query: String): DbQueryResult {
    val start = System.nanoTime()
    val scheme = if (config.useTls) "https" else "http"
    val dbParam = config.database.trim().takeIf(String::isNotEmpty)
      ?.let { "?database=${URLEncoder.encode(it, StandardCharsets.UTF_8)}" }
      .orEmpty()
    val uri = URI.create("$scheme://${config.host}:${config.port}/$dbParam")
    val trimmed = query.trim().trimEnd(';')
    val needsFormat = trimmed.startsWith("SELECT", ignoreCase = true) ||
      trimmed.startsWith("SHOW", ignoreCase = true) ||
      trimmed.startsWith("DESCRIBE", ignoreCase = true) ||
      trimmed.startsWith("DESC ", ignoreCase = true) ||
      trimmed.startsWith("WITH", ignoreCase = true)
    val hasFormat = Regex("""\bFORMAT\s+\w+\s*$""", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)
    val body = if (needsFormat && !hasFormat) "$trimmed FORMAT TSVWithNames" else trimmed

    val reqBuilder = HttpRequest.newBuilder(uri)
      .timeout(Duration.ofMillis(READ_TIMEOUT_MS.toLong()))
      .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
    if (config.username.isNotBlank()) {
      reqBuilder.header("X-ClickHouse-User", config.username)
    }
    if (password.isNotEmpty()) {
      reqBuilder.header("X-ClickHouse-Key", password)
    }

    val resp = httpClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
    val elapsed = (System.nanoTime() - start) / 1_000_000
    val text = resp.body().orEmpty()
    if (resp.statusCode() !in 200..299) {
      error("ClickHouse HTTP ${resp.statusCode()}: ${text.trim()}")
    }
    if (!needsFormat || hasFormat) {
      return DbQueryResult(
        columns = listOf("result"),
        rows = listOf(listOf(text.trim().ifEmpty { "OK" })),
        elapsedMs = elapsed,
        rawText = text.ifEmpty { "OK" },
      )
    }

    val lines = text.lines().filter { it.isNotEmpty() }
    if (lines.isEmpty()) {
      return DbQueryResult(listOf("result"), emptyList(), "0 rows", elapsed, "")
    }
    val columns = lines.first().split('\t')
    val rows = lines.drop(1).take(MAX_RESULT_ROWS).map { it.split('\t') }
    return DbQueryResult(columns = columns, rows = rows, elapsedMs = elapsed, rawText = text)
  }
}
