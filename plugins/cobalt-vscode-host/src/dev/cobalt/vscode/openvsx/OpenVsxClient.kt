package dev.cobalt.vscode.openvsx

import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.time.Duration
import java.util.HexFormat

data class OpenVsxExtension(
  val namespace: String,
  val name: String,
  val version: String,
  val displayName: String,
  val downloadUrl: String,
) {
  override fun toString(): String = "$displayName ($namespace.$name@$version)"
}

/**
 * Searches and downloads .vsix packages from the open-source Open VSX Registry.
 */
object OpenVsxClient {
  private const val BASE_URL = "https://open-vsx.org/api"
  private val httpClient: HttpClient = HttpClient.newBuilder()
    .connectTimeout(Duration.ofSeconds(10))
    .followRedirects(HttpClient.Redirect.NORMAL)
    .build()
  private val SHA256_HEX = Regex("[0-9a-f]{64}")

  fun search(query: String, size: Int = 20): List<OpenVsxExtension> {
    val encoded = URLEncoder.encode(query.trim(), StandardCharsets.UTF_8)
    val uri = URI.create("$BASE_URL/-/search?query=$encoded&size=$size")
    val req = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(20)).GET().build()
    val resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
    if (resp.statusCode() !in 200..299) {
      error("Open VSX search failed: HTTP ${resp.statusCode()}")
    }
    return parseSearchResults(resp.body())
  }

  /** Downloads the package and checks it against the SHA-256 that Open VSX publishes for it, if one exists. */
  fun downloadVsix(ext: OpenVsxExtension): Path {
    val fileBase = "$BASE_URL/${ext.namespace}/${ext.name}/${ext.version}/file/${ext.namespace}.${ext.name}-${ext.version}"
    val uri = URI.create(ext.downloadUrl.ifBlank { "$fileBase.vsix" })
    if (uri.scheme != "https") {
      error("Open VSX download refused: the address is not HTTPS")
    }
    val req = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(60)).GET().build()
    val tmp = Files.createTempFile("cobalt-openvsx-", ".vsix")
    var verified = false
    try {
      val resp = httpClient.send(req, HttpResponse.BodyHandlers.ofFile(tmp))
      if (resp.statusCode() !in 200..299) {
        error("Open VSX download failed: HTTP ${resp.statusCode()}")
      }
      val expected = publishedSha256("$fileBase.sha256")
      if (expected != null && !MessageDigest.isEqual(expected.toByteArray(), sha256Hex(tmp).toByteArray())) {
        error("Open VSX download refused: the SHA-256 does not match")
      }
      verified = true
      return tmp
    }
    finally {
      if (!verified) runCatching { Files.deleteIfExists(tmp) }
    }
  }

  /** Older packages have no published hash. Then the result is null, and only HTTPS protects the download. */
  private fun publishedSha256(url: String): String? {
    val req = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(20)).GET().build()
    val resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
    if (resp.statusCode() == 404) return null
    if (resp.statusCode() !in 200..299) {
      error("Open VSX hash download failed: HTTP ${resp.statusCode()}")
    }
    val hash = resp.body().trim().substringBefore(' ').lowercase()
    if (!SHA256_HEX.matches(hash)) {
      error("Open VSX hash download failed: the hash is not SHA-256")
    }
    return hash
  }

  private fun sha256Hex(file: Path): String {
    val digest = MessageDigest.getInstance("SHA-256")
    Files.newInputStream(file).use { input ->
      val buffer = ByteArray(64 * 1024)
      while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        digest.update(buffer, 0, count)
      }
    }
    return HexFormat.of().formatHex(digest.digest())
  }

  private fun parseSearchResults(json: String): List<OpenVsxExtension> {
    val extArrStart = Regex(""""extensions"\s*:\s*\[""").find(json) ?: return emptyList()
    val results = mutableListOf<OpenVsxExtension>()
    var i = extArrStart.range.last + 1
    while (i < json.length) {
      while (i < json.length && json[i] != '{' && json[i] != ']') i++
      if (i >= json.length || json[i] == ']') break
      val objStart = i
      var depth = 0
      var inString = false
      while (i < json.length) {
        val ch = json[i]
        if (inString) {
          if (ch == '\\' && i + 1 < json.length) i += 2 else { if (ch == '"') inString = false; i++ }
          continue
        }
        when (ch) {
          '"' -> inString = true
          '{' -> depth++
          '}' -> {
            depth--
            if (depth == 0) { i++; break }
          }
        }
        i++
      }
      val obj = json.substring(objStart, i)
      val ns = field(obj, "namespace") ?: continue
      val name = field(obj, "name") ?: continue
      val version = field(obj, "version") ?: "latest"
      val displayName = field(obj, "displayName") ?: name
      val download = Regex(""""download"\s*:\s*"([^"]+)"""").find(obj)?.groupValues?.get(1).orEmpty()
      results.add(OpenVsxExtension(ns, name, version, displayName, download))
    }
    return results
  }

  private fun field(obj: String, key: String): String? =
    Regex(""""$key"\s*:\s*"((?:\\.|[^"\\])*)"""").find(obj)?.groupValues?.get(1)
}
