package dev.cobalt.vscode.host

import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.coroutineToIndicator
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.io.NioFiles
import com.intellij.platform.ide.progress.withBackgroundProgress
import com.intellij.util.io.HttpRequests
import dev.cobalt.vscode.CobaltVsCodeBundle
import dev.cobalt.vscode.exthost.ExtensionHostException
import dev.cobalt.vscode.openvsx.downloadWithResume
import dev.cobalt.vscode.openvsx.sha256Hex
import dev.cobalt.vscode.store.currentPlatform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.BufferedInputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

private val LOG = logger<HostRuntime>()
private const val VERSION = "1.143.17232"
private const val ANY_EXECUTE_BIT = 0b001_001_001

/** The published SHA-256 of the package for each system. VSCodium has no package for Windows on ARM. */
private val PACKAGES = mapOf(
  "linux-x64" to "7ac6cec1343f2734be8ccf34bc8dbf5176e315295cec78ad34712f254d7f40ef",
  "linux-arm64" to "d90ce444e4fdc995b087b163e6400a59bf0f522c98cb80ea60963db83ab0d355",
  "darwin-x64" to "e6b3c23e3cc43964bc7e73352c5122db918fc09aaea00c176e5e87f6b0692621",
  "darwin-arm64" to "b1bd3cf61c96adc18699bda6fb4ced8d92deabf0b49e71ec0f8f5a42aac1278d",
  "win32-x64" to "63b6b364a7ed9a845d6a4d1ef44bad1fc00ce2188b39f044f7475e5ea5c09d72",
)

/** The extension host of VSCodium with its own Node. Cobalt downloads it one time, when the first extension starts. */
@Service(Service.Level.APP)
internal class HostRuntime(private val scope: CoroutineScope) {
  private var preparation: Deferred<Result<Path>>? = null

  /** Returns the folder of the extension host. Several extensions and windows wait for the same download. */
  suspend fun home(project: Project): Path {
    val folder = Path.of(System.getProperty("user.home"), ".cobalt", "vscode-host", VERSION)
    if (withContext(Dispatchers.IO) { Files.isDirectory(folder) }) return folder
    return prepare(project, folder).await().getOrThrow()
  }

  @Synchronized
  private fun prepare(project: Project, folder: Path): Deferred<Result<Path>> =
    preparation?.takeIf { it.isActive } ?: scope.async {
      try {
        if (!Files.isDirectory(folder)) {
          withBackgroundProgress(project, CobaltVsCodeBundle.message("vscode.host.download")) {
            withContext(Dispatchers.IO) { coroutineToIndicator { install(folder, ProgressManager.getGlobalProgressIndicator()) } }
          }
        }
        Result.success(folder)
      }
      catch (e: CancellationException) {
        // The user canceled the progress. The extensions that wait must get an answer.
        LOG.debug(e)
        Result.failure(ExtensionHostException(CobaltVsCodeBundle.message("vscode.host.download.canceled")))
      }
      catch (e: IOException) {
        LOG.warn("Cannot download the extension host", e)
        Result.failure(ExtensionHostException(CobaltVsCodeBundle.message("vscode.host.download.failed", e.message ?: e.javaClass.simpleName)))
      }
      catch (e: ExtensionHostException) {
        Result.failure(e)
      }
    }.also { preparation = it }

  private fun install(folder: Path, indicator: ProgressIndicator) {
    val platform = currentPlatform()
    val sha256 = PACKAGES[platform] ?: throw ExtensionHostException(CobaltVsCodeBundle.message("vscode.host.no.package", platform ?: System.getProperty("os.name")))
    Files.createDirectories(folder.parent)
    val archive = Files.createTempFile(folder.parent, "download", ".tar.gz")
    val staging = Files.createTempDirectory(folder.parent, "staging")
    try {
      val url = "https://github.com/VSCodium/vscodium/releases/download/$VERSION/vscodium-reh-$platform-$VERSION.tar.gz"
      downloadWithResume(url, archive, indicator) { HttpRequests.request(it).forceHttps(true).productNameAsUserAgent() }
      if (sha256Hex(archive, indicator) != sha256) throw ExtensionHostException(CobaltVsCodeBundle.message("vscode.error.hash.mismatch"))
      indicator.isIndeterminate = true
      indicator.text2 = CobaltVsCodeBundle.message("vscode.host.unpack")
      unpackTarGz(archive, staging, indicator)
      Files.move(staging, folder, StandardCopyOption.ATOMIC_MOVE)
    }
    finally {
      Files.deleteIfExists(archive)
      NioFiles.deleteRecursively(staging)
    }
  }

  companion object {
    fun getInstance(): HostRuntime = service()
  }
}

/** The packages hold only files and folders, so a link is an error. */
internal fun unpackTarGz(archive: Path, target: Path, indicator: ProgressIndicator) {
  TarArchiveInputStream(GzipCompressorInputStream(BufferedInputStream(Files.newInputStream(archive)))).use { input ->
    while (true) {
      indicator.checkCanceled()
      val entry = input.nextEntry ?: break
      val file = target.resolve(entry.name).normalize()
      if (!file.startsWith(target)) throw IOException("The archive has an unsafe path: ${entry.name}")
      when {
        entry.isDirectory -> Files.createDirectories(file)
        entry.isFile -> {
          Files.createDirectories(file.parent)
          Files.copy(input, file)
          if (entry.mode and ANY_EXECUTE_BIT != 0) NioFiles.setExecutable(file)
        }
        else -> throw IOException("The archive has an unexpected entry: ${entry.name}")
      }
    }
  }
}
