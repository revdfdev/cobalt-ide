package dev.cobalt.vscode.openvsx

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.util.io.HttpRequests
import com.intellij.util.io.RequestBuilder
import com.intellij.util.system.CpuArch
import com.intellij.util.system.OS
import dev.cobalt.vscode.CobaltVsCodeBundle
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat

data class OpenVsxExtension(
  val namespace: String,
  val name: String,
  val version: String,
  val displayName: String,
  val description: String,
  val iconUrl: String?,
) {
  val id: String get() = "$namespace.$name"
}

private data class OpenVsxPackage(val downloadUrl: String, val sha256Url: String?)

/**
 * Searches and downloads .vsix packages from the open-source Open VSX Registry.
 */
object OpenVsxClient {
  private const val BASE_URL = "https://open-vsx.org/api"
  private const val UNIVERSAL_PLATFORM = "universal"
  private const val MAX_ICON_BYTES = 2 * 1024 * 1024
  private val SHA256_HEX = Regex("[0-9a-f]{64}")

  fun search(query: String, size: Int = 20): List<OpenVsxExtension> {
    val response = parseObject(request("$BASE_URL/-/search?query=${encode(query.trim())}&size=$size").readString())
    val extensions = response.get("extensions")?.takeIf(JsonElement::isJsonArray)?.asJsonArray ?: return emptyList()
    return extensions.mapNotNull { element ->
      val extension = element as? JsonObject ?: return@mapNotNull null
      val name = extension.string("name") ?: return@mapNotNull null
      OpenVsxExtension(
        namespace = extension.string("namespace") ?: return@mapNotNull null,
        name = name,
        version = extension.string("version").orEmpty(),
        displayName = extension.string("displayName")?.ifBlank { null } ?: name,
        description = extension.string("description").orEmpty(),
        iconUrl = extension.files()?.string("icon"),
      )
    }
  }

  /** Downloads the package for this platform and checks it against the SHA-256 that Open VSX publishes for it, if one exists. */
  fun downloadVsix(extension: OpenVsxExtension, indicator: ProgressIndicator): Path {
    val vsixPackage = findPackage(extension, indicator)
    val file = Files.createTempFile("cobalt-openvsx-", ".vsix")
    var isVerified = false
    try {
      request(vsixPackage.downloadUrl).saveToFile(file, indicator)
      val expected = vsixPackage.sha256Url?.let { publishedSha256(it, indicator) }
      if (expected != null && expected != sha256Hex(file, indicator)) {
        error(CobaltVsCodeBundle.message("vscode.error.hash.mismatch"))
      }
      isVerified = true
      return file
    }
    finally {
      if (!isVerified) Files.deleteIfExists(file)
    }
  }

  fun downloadIcon(url: String): ByteArray? = request(url).connect { request ->
    request.inputStream.readNBytes(MAX_ICON_BYTES + 1).takeIf { it.size <= MAX_ICON_BYTES }
  }

  /**
   * An extension with native binaries has one package for each platform.
   * The search result links to an arbitrary one of them, so it must not be used for the download.
   */
  private fun findPackage(extension: OpenVsxExtension, indicator: ProgressIndicator): OpenVsxPackage {
    val extensionUrl = "$BASE_URL/${encode(extension.namespace)}/${encode(extension.name)}"
    val metadata = listOfNotNull(currentPlatform(), UNIVERSAL_PLATFORM).firstNotNullOfOrNull { platform ->
      readIfExists("$extensionUrl/$platform/latest", indicator)
    }
    val files = metadata?.let { parseObject(it).files() }
    val downloadUrl = files?.string("download") ?: error(CobaltVsCodeBundle.message("vscode.error.no.package", extension.displayName))
    return OpenVsxPackage(downloadUrl, files.string("sha256"))
  }

  /** Returns the platform name that VS Code uses in its packages. */
  private fun currentPlatform(): String? {
    val os = when (OS.CURRENT) {
      OS.Linux -> "linux"
      OS.macOS -> "darwin"
      OS.Windows -> "win32"
      else -> return null
    }
    val arch = when (CpuArch.CURRENT) {
      CpuArch.X86_64 -> "x64"
      CpuArch.ARM64 -> "arm64"
      else -> return null
    }
    return "$os-$arch"
  }

  /** Older packages have no published hash. Then the result is null, and only HTTPS protects the download. */
  private fun publishedSha256(url: String, indicator: ProgressIndicator): String? {
    val hash = readIfExists(url, indicator)?.trim()?.substringBefore(' ')?.lowercase() ?: return null
    if (!SHA256_HEX.matches(hash)) error(CobaltVsCodeBundle.message("vscode.error.hash.invalid"))
    return hash
  }

  private fun sha256Hex(file: Path, indicator: ProgressIndicator): String {
    val digest = MessageDigest.getInstance("SHA-256")
    Files.newInputStream(file).use { input ->
      val buffer = ByteArray(64 * 1024)
      while (true) {
        indicator.checkCanceled()
        val count = input.read(buffer)
        if (count < 0) break
        digest.update(buffer, 0, count)
      }
    }
    return HexFormat.of().formatHex(digest.digest())
  }

  private fun readIfExists(url: String, indicator: ProgressIndicator): String? = try {
    request(url).readString(indicator)
  }
  catch (e: HttpRequests.HttpStatusException) {
    if (e.statusCode != HttpURLConnection.HTTP_NOT_FOUND) throw e
    null
  }

  private fun request(url: String): RequestBuilder {
    if (URI.create(url).scheme != "https") error(CobaltVsCodeBundle.message("vscode.error.not.https"))
    return HttpRequests.request(url).forceHttps(true).productNameAsUserAgent()
  }

  private fun encode(text: String): String = URLEncoder.encode(text, StandardCharsets.UTF_8)

  private fun parseObject(json: String): JsonObject = JsonParser.parseString(json).asJsonObject

  private fun JsonObject.files(): JsonObject? = get("files") as? JsonObject

  private fun JsonObject.string(key: String): String? = get(key)?.takeIf(JsonElement::isJsonPrimitive)?.asString
}
