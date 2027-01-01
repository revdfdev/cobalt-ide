package dev.cobalt.run.launch

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import dev.cobalt.run.CobaltProcesses
import dev.cobalt.run.CobaltRunBundle
import java.nio.charset.StandardCharsets

private const val MAX_ERROR_LINES = 30

/** The builds that run before a debug session: Cargo for Rust, as CodeLLDB does, and the C or C++ compiler for one file. */
internal object LaunchBuild {
  /**
   * Runs `cargo` with [args] and `--message-format=json`, and returns the path of the executable that it built.
   * With more than one executable, it takes the last one, as CodeLLDB does when the arguments select one target.
   */
  @RequiresBackgroundThread
  fun cargoExecutable(args: List<String>, directory: String, indicator: ProgressIndicator): String {
    val output = run(listOf("cargo") + args + "--message-format=json", directory, indicator)
    val executables = output.lineSequence()
      .filter { it.startsWith("{") }
      .mapNotNull { line -> runCatching { Jsonc.parse(line) as? Map<*, *> }.getOrNull() }
      .filter { it["reason"] == "compiler-artifact" }
      .mapNotNull { it["executable"] as? String }
      .toList()
    return executables.lastOrNull() ?: throw LaunchException(CobaltRunBundle.message("launch.build.no.executable", args.joinToString(" ")))
  }

  /** Compiles one C or C++ file with debug information into [outputPath]. */
  @RequiresBackgroundThread
  fun compileFile(compiler: String, file: String, outputPath: String, directory: String, indicator: ProgressIndicator) {
    run(listOf(compiler, "-g", "-O0", file, "-o", outputPath), directory, indicator)
  }

  private fun run(command: List<String>, directory: String, indicator: ProgressIndicator): String {
    val binary = command.first()
    val binaryPath = CobaltProcesses.resolveBinary(binary)
                     ?: throw LaunchException(CobaltRunBundle.message("config.warning.tool.missing", binary))
    indicator.text = CobaltRunBundle.message("launch.build.progress", command.joinToString(" "))
    val commandLine = GeneralCommandLine(binaryPath)
      .withParameters(command.drop(1))
      .withWorkingDirectory(java.nio.file.Path.of(directory))
      .withCharset(StandardCharsets.UTF_8)
      .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.CONSOLE)
    val result = try {
      CapturingProcessHandler(commandLine).runProcessWithProgressIndicator(indicator)
    }
    catch (e: ExecutionException) {
      throw LaunchException(CobaltRunBundle.message("launch.build.failed.start", e.message ?: e.javaClass.simpleName))
    }
    if (result.isCancelled) throw LaunchException(CobaltRunBundle.message("launch.build.cancelled"))
    if (result.exitCode != 0) {
      val errors = result.stderr.lines().filter(String::isNotBlank).takeLast(MAX_ERROR_LINES).joinToString("\n")
      throw LaunchException(CobaltRunBundle.message("launch.build.failed", command.joinToString(" "), result.exitCode, errors))
    }
    return result.stdout
  }
}
