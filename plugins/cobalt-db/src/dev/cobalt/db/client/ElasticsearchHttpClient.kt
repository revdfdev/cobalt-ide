package dev.cobalt.db.client

import dev.cobalt.db.model.DbClient
import dev.cobalt.db.model.DbConnectionConfig
import dev.cobalt.db.model.DbQueryResult
import dev.cobalt.db.model.READ_TIMEOUT_MS
import java.net.URI
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration
import java.util.Base64

/**
 * Pure-Kotlin Elasticsearch REST client using the JDK HttpClient.
 * Supports Basic Auth (username + password) and ApiKey (set username to "ApiKey").
 */
class ElasticsearchHttpClient : DbClient {
  override fun listItems(config: DbConnectionConfig, password: String): List<String> {
    val result = execute(config, password, "GET /_cat/indices?h=index&s=index")
    return result.rawText.orEmpty().lines().map(String::trim).filter(String::isNotEmpty)
  }

  override fun defaultQueryForItem(config: DbConnectionConfig, item: String): String {
    return "POST /$item/_search\n{ \"query\": { \"match_all\": {} } }"
  }

  override fun execute(config: DbConnectionConfig, password: String, query: String): DbQueryResult {
    val start = System.nanoTime()
    val (method, path, body) = parseHttpQuery(query)
    val scheme = if (config.useTls) "https" else "http"
    val normalizedPath = if (path.startsWith('/')) path else "/$path"
    val uri = URI.create("$scheme://${config.host}:${config.port}$normalizedPath")

    val builder = HttpRequest.newBuilder(uri)
      .timeout(Duration.ofMillis(READ_TIMEOUT_MS.toLong()))
      .header("Content-Type", "application/json")
    if (password.isNotEmpty()) {
      requireCleartextAllowed("Elasticsearch", config.useTls, config.host)
    }
    if (config.username.equals("ApiKey", ignoreCase = true) && password.isNotEmpty()) {
      builder.header("Authorization", "ApiKey $password")
    } else if (config.username.isNotBlank() && password.isNotEmpty()) {
      val token = Base64.getEncoder().encodeToString("${config.username}:$password".toByteArray(StandardCharsets.UTF_8))
      builder.header("Authorization", "Basic $token")
    }
    when (method) {
      "POST" -> builder.POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
      "PUT" -> builder.PUT(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
      "PATCH" -> builder.method("PATCH", HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
      else -> if (body.isEmpty()) builder.method(method, HttpRequest.BodyPublishers.noBody())
              else builder.method(method, HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
    }

    val resp = sharedHttpClient.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream())
    val text = resp.readBoundedText()
    val elapsed = (System.nanoTime() - start) / 1_000_000
    if (resp.statusCode() !in 200..299) {
      error("Elasticsearch HTTP ${resp.statusCode()}: ${text.trim()}")
    }
    return DbQueryResult(
      columns = listOf("status", "body"),
      rows = listOf(listOf(resp.statusCode().toString(), text.take(200))),
      elapsedMs = elapsed,
      rawText = text,
    )
  }
}
