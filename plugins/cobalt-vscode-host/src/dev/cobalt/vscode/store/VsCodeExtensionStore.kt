package dev.cobalt.vscode.store

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.util.io.NioFiles
import com.intellij.openapi.util.text.StringUtil
import com.intellij.util.system.OS
import dev.cobalt.vscode.CobaltVsCodeBundle
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipFile
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants
import javax.xml.stream.XMLStreamException

data class InstalledVsCodeExtension(
  val id: String,
  val displayName: String,
  val version: String,
  val main: String,
  val rootDir: Path,
  val description: String,
  val publisher: String,
  val iconPath: Path?,
)

/**
 * Installs and manages .vsix packages under ~/.cobalt/vscode-extensions/ with
 * strict Zip Slip path validation.
 */
object VsCodeExtensionStore {
  private val LOG = logger<VsCodeExtensionStore>()
  private val SAFE_ID = Regex("[A-Za-z0-9][A-Za-z0-9_-]*\\.[A-Za-z0-9][A-Za-z0-9._-]*")
  /** Stops an archive that unpacks to a huge size. The Claude Code package holds a native binary and needs about 350 MB. */
  private const val MAX_EXTRACTED_BYTES = 2L * 1024 * 1024 * 1024
  private const val MAX_MANIFEST_BYTES = 1024 * 1024
  private val ANY_PLATFORM = setOf("", "undefined", UNIVERSAL_PLATFORM)
  private const val ANY_EXECUTE_BIT = 0b001_001_001

  fun extensionsDir(): Path =
    Path.of(System.getProperty("user.home"), ".cobalt", "vscode-extensions")

  fun listInstalled(root: Path = extensionsDir()): List<InstalledVsCodeExtension> {
    if (!Files.isDirectory(root)) return emptyList()
    return Files.list(root).use { stream ->
      stream.filter { Files.isDirectory(it) }
        .map { parseInstalled(it) }
        .toList()
        .filterNotNull()
        .sortedBy { it.displayName.lowercase() }
    }
  }

  /**
   * Refuses a package for a system other than [platform]. `null` means that VS Code has no name for this system.
   * Calls [beforeReplace] with the extension ID before it replaces the installed files.
   */
  fun installVsix(
    vsixPath: Path,
    indicator: ProgressIndicator,
    baseDir: Path = extensionsDir(),
    platform: String? = currentPlatform(),
    beforeReplace: (String) -> Unit = {},
  ): InstalledVsCodeExtension {
    checkPlatform(vsixPath, platform)
    Files.createDirectories(baseDir)
    val staging = Files.createTempDirectory(baseDir, "staging-")
    try {
      unzipSafely(vsixPath, staging, indicator)
      val extDir = staging.resolve("extension").takeIf { Files.isDirectory(it) } ?: staging
      val pkgJson = extDir.resolve("package.json")
      if (!Files.isRegularFile(pkgJson)) {
        error(CobaltVsCodeBundle.message("vscode.error.no.manifest"))
      }
      val meta = parsePackageJson(Files.readString(pkgJson, StandardCharsets.UTF_8), extDir)
      // The ID becomes the name of a folder that is deleted first, so an ID such as ".." must not get here.
      if (!SAFE_ID.matches(meta.id)) error(CobaltVsCodeBundle.message("vscode.error.invalid.id", meta.id))
      val target = baseDir.resolve(meta.id)
      beforeReplace(meta.id)
      deleteRecursively(target)
      Files.move(extDir, target)
      return parsePackageJson(Files.readString(target.resolve("package.json"), StandardCharsets.UTF_8), target)
    }
    finally {
      deleteRecursively(staging)
    }
  }

  /** A package with native programs is for one system only. On another system, it installs but its programs do not run. */
  private fun checkPlatform(vsixPath: Path, platform: String?) {
    val target = readTargetPlatform(vsixPath) ?: return
    if (platform != null && target != platform) error(CobaltVsCodeBundle.message("vscode.error.wrong.platform", target, platform))
  }

  /** Returns `null` for a package that names no system or is for all systems. */
  private fun readTargetPlatform(vsixPath: Path): String? {
    // The builder needs commons-io on the compile classpath.
    @Suppress("DEPRECATION")
    val manifest = ZipFile(vsixPath).use { zip ->
      val entry = zip.getEntry("extension.vsixmanifest") ?: return null
      zip.getInputStream(entry).use { it.readNBytes(MAX_MANIFEST_BYTES) }
    }
    val target = try {
      identityAttribute(manifest, "TargetPlatform")
    }
    catch (e: XMLStreamException) {
      LOG.warn("Cannot read the manifest of $vsixPath", e)
      null
    }
    return target?.takeIf { it !in ANY_PLATFORM }
  }

  private fun identityAttribute(manifest: ByteArray, name: String): String? {
    val factory = XMLInputFactory.newDefaultFactory()
    // The package is untrusted, so its manifest must not read other files or addresses.
    factory.setProperty(XMLInputFactory.SUPPORT_DTD, false)
    factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false)
    val reader = factory.createXMLStreamReader(manifest.inputStream())
    try {
      while (reader.hasNext()) {
        if (reader.next() == XMLStreamConstants.START_ELEMENT && reader.localName == "Identity") return reader.getAttributeValue(null, name)
      }
      return null
    }
    finally {
      reader.close()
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
    val translations = lazy(LazyThreadSafetyMode.NONE) { readTranslations(rootDir) }
    fun localized(key: String): String? {
      val value = pkg.string(key) ?: return null
      return if (value.startsWith('%') && value.endsWith('%')) translations.value?.string(value.trim('%')) else value
    }
    return InstalledVsCodeExtension(
      id = "$publisher.$name",
      displayName = localized("displayName")?.ifBlank { null } ?: name,
      version = pkg.string("version") ?: "0.0.0",
      main = pkg.string("main").orEmpty(),
      rootDir = rootDir,
      description = localized("description").orEmpty(),
      publisher = publisher,
      iconPath = pkg.string("icon")?.let { rootDir.resolve(it).normalize() }?.takeIf { it.startsWith(rootDir) },
    )
  }

  /** The manifest can hold a `%key%` instead of a text. The file `package.nls.json` then holds the text. */
  private fun readTranslations(rootDir: Path): JsonObject? {
    val file = rootDir.resolve("package.nls.json")
    if (!Files.isRegularFile(file)) return null
    return runCatching { JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)) as? JsonObject }.getOrNull()
  }

  private fun JsonObject.string(key: String): String? =
    get(key)?.takeIf(JsonElement::isJsonPrimitive)?.asString

  private fun unzipSafely(zipPath: Path, destDir: Path, indicator: ProgressIndicator) {
    val canonicalDest = destDir.toAbsolutePath().normalize()
    // The builder needs commons-io on the compile classpath.
    @Suppress("DEPRECATION")
    ZipFile(zipPath).use { zip ->
      val entries = zip.entries.toList()
      val declaredBytes = entries.sumOf { it.size.coerceAtLeast(0) }.coerceAtLeast(1)
      var totalBytes = 0L
      for (entry in entries) {
        val target = canonicalDest.resolve(entry.name).normalize()
        if (!target.startsWith(canonicalDest)) error(CobaltVsCodeBundle.message("vscode.error.unsafe.path", entry.name))
        if (entry.isDirectory) {
          Files.createDirectories(target)
          continue
        }
        Files.createDirectories(target.parent)
        zip.getInputStream(entry).use { input ->
          Files.newOutputStream(target).use { output ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
              indicator.checkCanceled()
              val count = input.read(buffer)
              if (count < 0) break
              // The size in the archive can be false, so count the bytes that come out.
              totalBytes += count
              if (totalBytes > MAX_EXTRACTED_BYTES) {
                error(CobaltVsCodeBundle.message("vscode.error.too.large", StringUtil.formatFileSize(MAX_EXTRACTED_BYTES)))
              }
              output.write(buffer, 0, count)
              indicator.fraction = (totalBytes.toDouble() / declaredBytes).coerceAtMost(1.0)
            }
          }
        }
        if (OS.CURRENT != OS.Windows && entry.isExecutable()) NioFiles.setExecutable(target)
      }
    }
  }

  private fun ZipArchiveEntry.isExecutable(): Boolean =
    platform == ZipArchiveEntry.PLATFORM_UNIX && (unixMode and ANY_EXECUTE_BIT) != 0

  private fun deleteRecursively(path: Path) {
    if (!Files.exists(path)) return
    Files.walk(path).use { stream ->
      stream.sorted(Comparator.reverseOrder()).forEach { runCatching { Files.deleteIfExists(it) } }
    }
  }
}
