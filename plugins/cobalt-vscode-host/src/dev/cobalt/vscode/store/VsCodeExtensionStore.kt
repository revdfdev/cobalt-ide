package dev.cobalt.vscode.store

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import dev.cobalt.vscode.CobaltVsCodeBundle
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipInputStream

data class InstalledVsCodeExtension(
  val id: String,
  val displayName: String,
  val version: String,
  val main: String,
  val rootDir: Path,
  val viewIds: List<String>,
) {
  override fun toString(): String = "$displayName ($id@$version)"
}

/**
 * Installs and manages .vsix packages under ~/.cobalt/vscode-extensions/ with
 * strict Zip Slip path validation.
 */
object VsCodeExtensionStore {
  private val SAFE_ID = Regex("[A-Za-z0-9][A-Za-z0-9_-]*\\.[A-Za-z0-9][A-Za-z0-9._-]*")
  private const val MAX_EXTRACTED_BYTES = 256L * 1024 * 1024

  fun extensionsDir(): Path =
    Path.of(System.getProperty("user.home"), ".cobalt", "vscode-extensions")

  fun listInstalled(): List<InstalledVsCodeExtension> {
    val root = extensionsDir()
    if (!Files.isDirectory(root)) return emptyList()
    return Files.list(root).use { stream ->
      stream.filter { Files.isDirectory(it) }
        .map { parseInstalled(it) }
        .toList()
        .filterNotNull()
        .sortedBy { it.displayName.lowercase() }
    }
  }

  fun installVsix(vsixPath: Path): InstalledVsCodeExtension {
    val baseDir = extensionsDir()
    Files.createDirectories(baseDir)
    val staging = Files.createTempDirectory(baseDir, "staging-")
    try {
      unzipSafely(vsixPath, staging)
      val extDir = staging.resolve("extension").takeIf { Files.isDirectory(it) } ?: staging
      val pkgJson = extDir.resolve("package.json")
      if (!Files.isRegularFile(pkgJson)) {
        error("Invalid .vsix package: missing extension/package.json")
      }
      val meta = parsePackageJson(Files.readString(pkgJson, StandardCharsets.UTF_8), extDir)
      // The ID becomes the name of a folder that is deleted first, so an ID such as ".." must not get here.
      if (!SAFE_ID.matches(meta.id)) error(CobaltVsCodeBundle.message("vscode.error.invalid.id", meta.id))
      val target = baseDir.resolve(meta.id)
      deleteRecursively(target)
      Files.move(extDir, target)
      return meta.copy(rootDir = target)
    } finally {
      deleteRecursively(staging)
    }
  }

  fun uninstall(ext: InstalledVsCodeExtension) {
    deleteRecursively(ext.rootDir)
  }

  private fun parseInstalled(dir: Path): InstalledVsCodeExtension? {
    val pkg = dir.resolve("package.json")
    if (!Files.isRegularFile(pkg)) return null
    val content = runCatching { Files.readString(pkg, StandardCharsets.UTF_8) }.getOrNull() ?: return null
    return runCatching { parsePackageJson(content, dir) }.getOrNull()
  }

  private fun parsePackageJson(json: String, rootDir: Path): InstalledVsCodeExtension {
    val pkg = JsonParser.parseString(json).asJsonObject
    val name = pkg.string("name") ?: error("package.json missing name")
    val publisher = pkg.string("publisher") ?: "local"
    val displayName = pkg.string("displayName")?.takeIf { !it.startsWith('%') } ?: name
    val version = pkg.string("version") ?: "0.0.0"
    val main = pkg.string("main").orEmpty()
    val views = (pkg.get("contributes") as? JsonObject)?.get("views") as? JsonObject
    val viewIds = views?.entrySet().orEmpty()
      .flatMap { (_, group) -> if (group.isJsonArray) group.asJsonArray.toList() else emptyList() }
      .mapNotNull { (it as? JsonObject)?.string("id") }
      .distinct()
    return InstalledVsCodeExtension(
      id = "$publisher.$name",
      displayName = displayName,
      version = version,
      main = main,
      rootDir = rootDir,
      viewIds = viewIds,
    )
  }

  private fun JsonObject.string(key: String): String? =
    get(key)?.takeIf(JsonElement::isJsonPrimitive)?.asString

  private fun unzipSafely(zipPath: Path, destDir: Path) {
    val canonicalDest = destDir.toAbsolutePath().normalize()
    var totalBytes = 0L
    ZipInputStream(Files.newInputStream(zipPath)).use { zis ->
      var entry = zis.nextEntry
      while (entry != null) {
        val target = canonicalDest.resolve(entry.name).normalize()
        if (!target.startsWith(canonicalDest)) {
          error("Blocked Zip Slip path in .vsix: ${entry.name}")
        }
        if (entry.isDirectory) {
          Files.createDirectories(target)
        } else {
          Files.createDirectories(target.parent)
          Files.newOutputStream(target).use { out ->
            val buf = ByteArray(8192)
            while (true) {
              val read = zis.read(buf)
              if (read <= 0) break
              totalBytes += read
              if (totalBytes > MAX_EXTRACTED_BYTES) error(".vsix exceeds 256 MB safety limit")
              out.write(buf, 0, read)
            }
          }
        }
        zis.closeEntry()
        entry = zis.nextEntry
      }
    }
  }

  private fun deleteRecursively(path: Path) {
    if (!Files.exists(path)) return
    Files.walk(path).use { stream ->
      stream.sorted(Comparator.reverseOrder()).forEach { runCatching { Files.deleteIfExists(it) } }
    }
  }
}
