package dev.cobalt.debug

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.SystemInfo
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

private val LOG = logger<DebugToolLocator>()

private const val PROBE_TIMEOUT_MS = 10_000

/** Finds the debug tools. A path in [CobaltDebugSettings] wins over the PATH. */
internal object DebugToolLocator {
  private val lldbDapNames: List<String> =
    listOf("lldb-dap") + (22 downTo 17).map { "lldb-dap-$it" } + listOf("lldb-vscode") + (16 downTo 14).map { "lldb-vscode-$it" }

  val defaultJsDebugServer: Path
    get() = PathManager.getConfigDir().resolve("cobalt-debug").resolve("js-debug").resolve("src").resolve("dapDebugServer.js")

  fun delve(paths: CobaltDebugSettings.Paths): String? = find(paths.delvePath, listOf("dlv"), goBinDirectories())

  fun lldbDap(paths: CobaltDebugSettings.Paths): String? =
    find(paths.lldbDapPath, lldbDapNames, llvmDirectories()) ?: xcrunLldbDap()

  fun gdb(paths: CobaltDebugSettings.Paths): String? = find(paths.gdbPath, listOf("gdb"), emptyList())

  fun node(paths: CobaltDebugSettings.Paths): String? = find(paths.nodePath, listOf("node"), emptyList())

  fun go(): String? = find(null, listOf("go"), listOf(Path.of("/usr/local/go/bin")))

  fun jsDebugServer(paths: CobaltDebugSettings.Paths): String? {
    configured(paths.jsDebugServerPath)?.let { return it }
    return defaultJsDebugServer.takeIf { Files.isRegularFile(it) }?.toString()
  }

  /**
   * Returns the LLDB commands that load the Rust formatters of the active rustup toolchain.
   *
   * With them, LLDB shows the content of `Vec`, `String`, `Option` and `HashMap`. They change nothing for C or C++.
   */
  fun rustFormatterCommands(): List<String> {
    val rustc = find(null, listOf("rustc"), listOf(Path.of(System.getProperty("user.home"), ".cargo", "bin"))) ?: return emptyList()
    val sysroot = runAndRead(listOf(rustc, "--print", "sysroot")) ?: return emptyList()
    val etc = Path.of(sysroot).resolve("lib").resolve("rustlib").resolve("etc")
    val lookup = etc.resolve("lldb_lookup.py")
    val commands = etc.resolve("lldb_commands")
    if (!Files.isRegularFile(lookup) || !Files.isRegularFile(commands)) {
      return emptyList()
    }
    return listOf(
      "command script import \"${lookup.toString().replace('\\', '/')}\"",
      "command source -s 0 \"${commands.toString().replace('\\', '/')}\"",
    )
  }

  private fun find(configuredPath: String?, names: List<String>, directories: List<Path>): String? {
    configured(configuredPath)?.let { return it }
    for (name in names) {
      for (candidate in executableNames(name)) {
        PathEnvironmentVariableUtil.findInPath(candidate)?.let { return it.path }
      }
    }
    for (directory in directories) {
      for (name in names) {
        for (candidate in executableNames(name)) {
          val file = directory.resolve(candidate)
          if (Files.isRegularFile(file) && Files.isExecutable(file)) {
            return file.toString()
          }
        }
      }
    }
    return null
  }

  private fun configured(path: String?): String? = path?.trim()?.takeIf { it.isNotEmpty() }

  private fun executableNames(name: String): List<String> = if (SystemInfo.isWindows) listOf("$name.exe", name) else listOf(name)

  private fun goBinDirectories(): List<Path> {
    val goPath = System.getenv("GOPATH").orEmpty().split(File.pathSeparator).filter { it.isNotBlank() }.map { Path.of(it, "bin") }
    return goPath + Path.of(System.getProperty("user.home"), "go", "bin")
  }

  private fun llvmDirectories(): List<Path> = when {
    SystemInfo.isMac -> listOf(Path.of("/opt/homebrew/opt/llvm/bin"), Path.of("/usr/local/opt/llvm/bin"))
    SystemInfo.isWindows -> listOf(Path.of("C:\\Program Files\\LLVM\\bin"))
    else -> (22 downTo 17).map { Path.of("/usr/lib/llvm-$it/bin") }
  }

  private fun xcrunLldbDap(): String? {
    if (!SystemInfo.isMac) {
      return null
    }
    return runAndRead(listOf("xcrun", "-f", "lldb-dap"))?.takeIf { Files.isRegularFile(Path.of(it)) }
  }

  private fun runAndRead(command: List<String>): String? {
    return try {
      val output = CapturingProcessHandler(GeneralCommandLine(command)).runProcess(PROBE_TIMEOUT_MS)
      if (output.isTimeout || output.exitCode != 0) null else output.stdout.trim().takeIf { it.isNotEmpty() }
    }
    catch (e: com.intellij.execution.ExecutionException) {
      LOG.debug(e)
      null
    }
  }
}
