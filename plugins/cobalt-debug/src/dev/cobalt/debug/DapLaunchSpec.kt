package dev.cobalt.debug

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.openapi.project.Project
import com.intellij.util.execution.ParametersListUtil
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.charset.StandardCharsets

/** How Cobalt talks to a debug adapter. */
internal sealed interface DapTransport {
  /** The adapter reads DAP messages from its standard input. */
  data object Stdio : DapTransport

  /** Cobalt starts the adapter, and the adapter listens on [port]. */
  data class Tcp(val port: Int) : DapTransport

  /** The adapter already runs and listens on [port]. A child session of js-debug uses it. */
  data class Existing(val port: Int) : DapTransport
}

/** Everything that a debug session needs to start one adapter and send its launch or attach request. */
internal class DapLaunchSpec(
  val kind: DebugAdapterKind,
  val adapterCommand: List<String>,
  val transport: DapTransport,
  val request: DebugRequest,
  val arguments: Map<String, Any?>,
  val workingDirectory: String,
) {
  /** A spec for a child session that js-debug asks for with a `startDebugging` request. */
  fun child(port: Int, request: DebugRequest, configuration: Map<String, Any?>): DapLaunchSpec =
    DapLaunchSpec(kind, emptyList(), DapTransport.Existing(port), request, configuration, workingDirectory)
}

internal object DapLaunchSpecs {
  private const val LOOPBACK = "127.0.0.1"

  /** Finds the adapter and builds the launch or attach arguments. It can run processes, so call it off the EDT. */
  fun create(project: Project, options: CobaltDebugOptions, sessionName: String): DapLaunchSpec {
    val paths = CobaltDebugSettings.getInstance().state
    val workingDirectory = workingDirectory(project, options)
    return when (options.adapter) {
      DebugAdapterKind.DELVE -> {
        val delve = DebugToolLocator.delve(paths) ?: throw ExecutionException(CobaltDebugBundle.message("adapter.missing.delve"))
        val port = freePort()
        DapLaunchSpec(
          DebugAdapterKind.DELVE, listOf(delve, "dap", "--listen=$LOOPBACK:$port"), DapTransport.Tcp(port),
          options.request, delveArguments(options, sessionName, workingDirectory), workingDirectory,
        )
      }
      DebugAdapterKind.LLDB -> {
        val lldbDap = DebugToolLocator.lldbDap(paths) ?: throw ExecutionException(CobaltDebugBundle.message("adapter.missing.lldb"))
        DapLaunchSpec(
          DebugAdapterKind.LLDB, listOf(lldbDap), DapTransport.Stdio,
          options.request, lldbArguments(options, sessionName, workingDirectory), workingDirectory,
        )
      }
      DebugAdapterKind.GDB -> {
        val gdb = DebugToolLocator.gdb(paths) ?: throw ExecutionException(CobaltDebugBundle.message("adapter.missing.gdb"))
        DapLaunchSpec(
          DebugAdapterKind.GDB, listOf(gdb, "--interpreter=dap"), DapTransport.Stdio,
          options.request, gdbArguments(options, sessionName, workingDirectory), workingDirectory,
        )
      }
      DebugAdapterKind.JS_DEBUG -> {
        val node = DebugToolLocator.node(paths) ?: throw ExecutionException(CobaltDebugBundle.message("adapter.missing.node"))
        val server = DebugToolLocator.jsDebugServer(paths)
                     ?: throw ExecutionException(CobaltDebugBundle.message("adapter.missing.jsDebug", DebugToolLocator.defaultJsDebugServer.toString()))
        val port = freePort()
        DapLaunchSpec(
          DebugAdapterKind.JS_DEBUG, listOf(node, server, port.toString(), LOOPBACK), DapTransport.Tcp(port),
          options.request, jsDebugArguments(options, sessionName, workingDirectory, node), workingDirectory,
        )
      }
    }
  }

  /** The command line of the Run executor: the program without a debugger. */
  fun runCommandLine(project: Project, options: CobaltDebugOptions): GeneralCommandLine {
    val workingDirectory = workingDirectory(project, options)
    val program = options.program.orEmpty().trim()
    val arguments = ParametersListUtil.parse(options.programArguments.orEmpty())
    val paths = CobaltDebugSettings.getInstance().state
    val command = when (options.adapter) {
      DebugAdapterKind.DELVE -> {
        val go = DebugToolLocator.go() ?: throw ExecutionException(CobaltDebugBundle.message("run.error.go"))
        when (options.goMode) {
          GoMode.DEBUG -> listOf(go, "run", program) + arguments
          GoMode.TEST -> listOf(go, "test", program) + (if (arguments.isEmpty()) emptyList() else listOf("-args") + arguments)
          GoMode.EXEC -> listOf(resolve(program, workingDirectory)) + arguments
        }
      }
      DebugAdapterKind.LLDB, DebugAdapterKind.GDB -> listOf(resolve(program, workingDirectory)) + arguments
      DebugAdapterKind.JS_DEBUG -> {
        val node = DebugToolLocator.node(paths) ?: throw ExecutionException(CobaltDebugBundle.message("run.error.node"))
        listOf(node, resolve(program, workingDirectory)) + arguments
      }
    }
    return GeneralCommandLine(command)
      .withWorkDirectory(workingDirectory)
      .withEnvironment(options.environment)
      .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.CONSOLE)
      .withCharset(StandardCharsets.UTF_8)
  }

  private fun delveArguments(options: CobaltDebugOptions, sessionName: String, workingDirectory: String): Map<String, Any?> {
    return when (options.request) {
      DebugRequest.LAUNCH -> linkedMapOf(
        "name" to sessionName,
        "type" to "go",
        "request" to "launch",
        "mode" to options.goMode.dapValue,
        "program" to resolve(options.program.orEmpty().trim(), workingDirectory),
        "args" to ParametersListUtil.parse(options.programArguments.orEmpty()),
        "cwd" to workingDirectory,
        "env" to LinkedHashMap(options.environment),
        "stopOnEntry" to options.stopOnEntry,
      )
      DebugRequest.ATTACH -> linkedMapOf(
        "name" to sessionName,
        "type" to "go",
        "request" to "attach",
        "mode" to "local",
        "processId" to options.processId,
        "cwd" to workingDirectory,
      )
    }
  }

  private fun lldbArguments(options: CobaltDebugOptions, sessionName: String, workingDirectory: String): Map<String, Any?> {
    val initCommands = DebugToolLocator.rustFormatterCommands()
    return when (options.request) {
      DebugRequest.LAUNCH -> linkedMapOf(
        "name" to sessionName,
        "program" to resolve(options.program.orEmpty().trim(), workingDirectory),
        "args" to ParametersListUtil.parse(options.programArguments.orEmpty()),
        "cwd" to workingDirectory,
        // The list form works with old and new versions of lldb-dap.
        "env" to options.environment.map { (name, value) -> "$name=$value" },
        "stopOnEntry" to options.stopOnEntry,
        "initCommands" to initCommands,
      )
      DebugRequest.ATTACH -> linkedMapOf(
        "name" to sessionName,
        "pid" to options.processId,
        "initCommands" to initCommands,
      )
    }
  }

  private fun gdbArguments(options: CobaltDebugOptions, sessionName: String, workingDirectory: String): Map<String, Any?> {
    return when (options.request) {
      DebugRequest.LAUNCH -> linkedMapOf(
        "name" to sessionName,
        "program" to resolve(options.program.orEmpty().trim(), workingDirectory),
        "args" to ParametersListUtil.parse(options.programArguments.orEmpty()),
        "cwd" to workingDirectory,
        "env" to LinkedHashMap(options.environment),
        "stopAtBeginningOfMainSubprogram" to options.stopOnEntry,
      )
      DebugRequest.ATTACH -> linkedMapOf(
        "name" to sessionName,
        "pid" to options.processId,
      )
    }
  }

  private fun jsDebugArguments(options: CobaltDebugOptions, sessionName: String, workingDirectory: String, node: String): Map<String, Any?> {
    return when (options.request) {
      DebugRequest.LAUNCH -> linkedMapOf(
        "name" to sessionName,
        "type" to "pwa-node",
        "request" to "launch",
        "program" to resolve(options.program.orEmpty().trim(), workingDirectory),
        "args" to ParametersListUtil.parse(options.programArguments.orEmpty()),
        "cwd" to workingDirectory,
        "env" to LinkedHashMap(options.environment),
        "runtimeExecutable" to node,
        "console" to "internalConsole",
        "outputCapture" to "std",
        "sourceMaps" to true,
        "stopOnEntry" to options.stopOnEntry,
      )
      DebugRequest.ATTACH -> linkedMapOf(
        "name" to sessionName,
        "type" to "pwa-node",
        "request" to "attach",
        "address" to LOOPBACK,
        "port" to options.attachPort,
        "cwd" to workingDirectory,
      )
    }
  }

  private fun workingDirectory(project: Project, options: CobaltDebugOptions): String =
    options.workingDirectory?.trim()?.takeIf { it.isNotEmpty() } ?: project.basePath ?: System.getProperty("user.home")

  private fun resolve(program: String, workingDirectory: String): String {
    val file = File(program)
    return if (file.isAbsolute || program.isEmpty()) program else File(workingDirectory, program).path
  }

  private fun freePort(): Int = ServerSocket(0, 0, InetAddress.getLoopbackAddress()).use { it.localPort }
}
