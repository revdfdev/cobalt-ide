package dev.cobalt.vscode.store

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
      val target = baseDir.resolve(meta.id.replace(Regex("[^A-Za-z0-9._-]"), "_"))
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
    val name = extractStringField(json, "name") ?: error("package.json missing name")
    val publisher = extractStringField(json, "publisher") ?: "local"
    val displayName = extractStringField(json, "displayName")?.takeIf { !it.startsWith('%') } ?: name
    val version = extractStringField(json, "version") ?: "0.0.0"
    val main = extractStringField(json, "main").orEmpty()
    val viewIds = Regex(""""id"\s*:\s*"([^"]+)"""")
      .findAll(extractViewsBlock(json))
      .map { it.groupValues[1] }
      .distinct()
      .toList()
    return InstalledVsCodeExtension(
      id = "$publisher.$name",
      displayName = displayName,
      version = version,
      main = main,
      rootDir = rootDir,
      viewIds = viewIds,
    )
  }

  private fun extractStringField(json: String, key: String): String? =
    Regex(""""$key"\s*:\s*"((?:\\.|[^"\\])*)"""").find(json)?.groupValues?.get(1)

  private fun extractViewsBlock(json: String): String {
    val m = Regex(""""views"\s*:\s*\{""").find(json) ?: return ""
    var i = m.range.last + 1
    var depth = 1
    val start = i
    while (i < json.length && depth > 0) {
      when (json[i]) {
        '{' -> depth++
        '}' -> depth--
      }
      i++
    }
    return if (depth == 0) json.substring(start, i - 1) else ""
  }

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
