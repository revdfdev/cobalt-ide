package dev.cobalt.db.client

import dev.cobalt.db.model.CONNECT_TIMEOUT_MS
import dev.cobalt.db.model.DbClient
import dev.cobalt.db.model.DbConnectionConfig
import dev.cobalt.db.model.DbQueryResult
import dev.cobalt.db.model.READ_TIMEOUT_MS
import java.io.InputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration

/**
 * Pure-Kotlin Typesense REST client using the JDK HttpClient.
 * Uses X-TYPESENSE-API-KEY header with key stored in PasswordSafe.
 */
class TypesenseHttpClient : DbClient {
  override fun listItems(config: DbConnectionConfig, password: String): List<String> {
    val result = execute(config, password, "GET /collections")
    return extractTopLevelNames(result.rawText.orEmpty())
  }

  override fun defaultQueryForItem(config: DbConnectionConfig, item: String): String {
    return "GET /collections/$item/documents/search?q=*"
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
      requireCleartextAllowed("Typesense", config.useTls, config.host)
      builder.header("X-TYPESENSE-API-KEY", password)
    }
    when (method) {
      "POST" -> builder.POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
      "PUT" -> builder.PUT(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
      "PATCH" -> builder.method("PATCH", HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
      "DELETE" -> builder.DELETE()
      else -> builder.GET()
    }

    val resp = sharedHttpClient.send(builder.build(), HttpResponse.BodyHandlers.ofInputStream())
    val text = resp.readBoundedText()
    val elapsed = (System.nanoTime() - start) / 1_000_000
    if (resp.statusCode() !in 200..299) {
      error("Typesense HTTP ${resp.statusCode()}: ${text.trim()}")
    }
    return DbQueryResult(
      columns = listOf("status", "body"),
      rows = listOf(listOf(resp.statusCode().toString(), text.take(200))),
      elapsedMs = elapsed,
      rawText = text,
    )
  }
}

internal val sharedHttpClient: HttpClient = HttpClient.newBuilder()
  .connectTimeout(Duration.ofMillis(CONNECT_TIMEOUT_MS.toLong()))
  .build()

private const val MAX_HTTP_BODY_BYTES = 64 * 1024 * 1024

/** The server decides the size of the body, so the read stops at [MAX_HTTP_BODY_BYTES]. */
internal fun HttpResponse<InputStream>.readBoundedText(): String = body().use { stream ->
  val bytes = stream.readNBytes(MAX_HTTP_BODY_BYTES + 1)
  if (bytes.size > MAX_HTTP_BODY_BYTES) error("HTTP response is larger than ${MAX_HTTP_BODY_BYTES / (1024 * 1024)} MB")
  String(bytes, StandardCharsets.UTF_8)
}

internal fun parseHttpQuery(raw: String): Triple<String, String, String> {
  val lines = raw.trim().lines()
  val first = lines.firstOrNull().orEmpty().trim()
  val body = if (lines.size > 1) lines.drop(1).joinToString("\n").trim() else ""
  val parts = first.split(Regex("\\s+"), limit = 2)
  val knownMethods = setOf("GET", "POST", "PUT", "PATCH", "DELETE")
  return if (parts.size == 2 && parts[0].uppercase() in knownMethods) {
    Triple(parts[0].uppercase(), parts[1], body)
  } else {
    Triple(if (body.isNotEmpty()) "POST" else "GET", first.ifEmpty { "/" }, body)
  }
}

private fun extractTopLevelNames(json: String): List<String> {
  val names = mutableListOf<String>()
  val nameAtDepth = Regex("""^"name"\s*:\s*"((?:\\.|[^"\\])*)"""")
  var depth = 0
  var inString = false
  var i = 0
  while (i < json.length) {
    val ch = json[i]
    if (inString) {
      if (ch == '\\' && i + 1 < json.length) i += 2 else {
        if (ch == '"') inString = false
        i++
      }
      continue
    }
    when (ch) {
      '"' -> {
        if (depth == 1) {
          val match = nameAtDepth.find(json.substring(i))
          if (match != null) {
            names.add(match.groupValues[1])
            i += match.value.length
            continue
          }
        }
        inString = true
      }
      '{' -> depth++
      '}' -> if (depth > 0) depth--
    }
    i++
  }
  return names.distinct()
}
