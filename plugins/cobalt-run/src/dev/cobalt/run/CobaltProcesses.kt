package dev.cobalt.run

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.PtyCommandLine
import com.intellij.execution.process.KillableProcessHandler
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessTerminatedListener
import com.intellij.util.io.BaseOutputReader
import java.nio.charset.StandardCharsets
import java.nio.file.Path

private const val TERMINAL_COLUMNS = 120

/** Starts the commands of the Cobalt Run panel and of the Cobalt run configurations in the same way. */
internal object CobaltProcesses {
  /**
   * Starts [binaryPath] with [args] in [directory] with a PTY, so the output looks as in a terminal.
   * The process starts at once. Its output starts after `startNotify()`.
   */
  @Throws(ExecutionException::class)
  fun start(
    binaryPath: String,
    args: List<String>,
    directory: String,
    environment: Map<String, String>,
    passParentEnvironment: Boolean,
  ): ProcessHandler {
    val commandLine = PtyCommandLine()
      .withConsoleMode(false)
      .withInitialColumns(TERMINAL_COLUMNS)
      .withExePath(binaryPath)
      .withParameters(args)
      .withWorkingDirectory(Path.of(directory))
      .withCharset(StandardCharsets.UTF_8)
      .withEnvironment(environment)
      .withParentEnvironmentType(
        if (passParentEnvironment) GeneralCommandLine.ParentEnvironmentType.CONSOLE
        else GeneralCommandLine.ParentEnvironmentType.NONE
      )
    val handler = object : KillableProcessHandler(commandLine) {
      override fun readerOptions(): BaseOutputReader.Options = BaseOutputReader.Options.forTerminalPtyProcess()
    }
    ProcessTerminatedListener.attach(handler)
    return handler
  }

  /** The path of [binary]: [binary] itself when it is a path, or the first match on `PATH`. `null` when it is not on `PATH`. */
  fun resolveBinary(binary: String): String? =
    if ('/' in binary || '\\' in binary) binary else CobaltProjectDetector.findBinary(binary)
}
