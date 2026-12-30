package dev.cobalt.db.client

import dev.cobalt.db.model.DbClient
import dev.cobalt.db.model.DbColumn
import dev.cobalt.db.model.DbConnectionConfig
import dev.cobalt.db.model.DbItem
import dev.cobalt.db.model.DbKind
import dev.cobalt.db.model.DbQueryResult
import dev.cobalt.db.model.MAX_RESULT_ROWS
import dev.cobalt.db.model.READ_TIMEOUT_MS
import dev.cobalt.db.model.firstColumn
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration

/**
 * Pure-Kotlin ClickHouse HTTP/HTTPS client using the JDK HttpClient.
 * Auth uses X-ClickHouse-User and X-ClickHouse-Key headers.
 */
class ClickHouseHttpClient : DbClient {
  override fun listItems(config: DbConnectionConfig, password: String): List<DbItem> {
    val result = execute(config, password, "SELECT name, engine FROM system.tables WHERE database = currentDatabase() ORDER BY name")
    return result.rows.map { (name, engine) -> DbItem(name.orEmpty(), isView = engine.orEmpty().endsWith("View")) }
  }

  override fun listDatabases(config: DbConnectionConfig, password: String): List<String> =
    execute(config.copy(database = ""), password, "SHOW DATABASES").firstColumn()

  override fun listColumns(config: DbConnectionConfig, password: String, item: String): List<DbColumn> {
    val name = item.replace("\\", "\\\\").replace("'", "\\'")
    return execute(config, password, "SELECT name, type FROM system.columns WHERE database = currentDatabase() AND table = '$name' ORDER BY position")
      .rows.map { (column, type) -> DbColumn(column.orEmpty(), type.orEmpty()) }
  }

  override fun defaultQueryForItem(config: DbConnectionConfig, item: String): String = "SELECT * FROM ${quoteName(DbKind.CLICKHOUSE, item)}"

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
      requireCleartextAllowed("ClickHouse", config.useTls, config.host)
      reqBuilder.header("X-ClickHouse-Key", password)
    }

    val resp = sharedHttpClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofInputStream())
    val text = resp.readBoundedText()
    val elapsed = (System.nanoTime() - start) / 1_000_000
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

    // A row with one empty text is an empty line, so only the last line break goes.
    val lines = text.removeSuffix("\n").split('\n')
    if (text.isEmpty()) {
      return DbQueryResult(listOf("result"), emptyList(), "0 rows", elapsed, "")
    }
    val columns = lines.first().split('\t').map { unescape(it).orEmpty() }
    val rows = lines.drop(1).take(MAX_RESULT_ROWS).map { line -> line.split('\t').map(::unescape) }
    return DbQueryResult(columns = columns, rows = rows, elapsedMs = elapsed)
  }

  /** Reads one value of the TabSeparated format. */
  private fun unescape(value: String): String? {
    if (value == "\\N") return null
    if ('\\' !in value) return value
    return buildString(value.length) {
      var i = 0
      while (i < value.length) {
        val char = value[i++]
        if (char != '\\' || i == value.length) {
          append(char)
          continue
        }
        append(when (val escaped = value[i++]) {
          'b' -> '\b'
          'f' -> '\u000C'
          'n' -> '\n'
          'r' -> '\r'
          't' -> '\t'
          '0' -> '\u0000'
          else -> escaped
        })
      }
    }
  }
}
