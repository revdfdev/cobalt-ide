package dev.cobalt.debug

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.SystemInfo
import com.intellij.util.execution.ParametersListUtil
import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.SecureRandom
import java.util.HexFormat

/** Where a debug adapter listens. */
internal sealed interface DapEndpoint {
  /** A TCP port on 127.0.0.1 behind `cobalt-dap-proxy.js`. A client sends [token] and a line feed first. */
  data class TokenLoopback(val port: Int, val token: String) : DapEndpoint

  /** A Unix domain socket in a folder that only the current user can open. */
  data class UnixSocket(val path: Path) : DapEndpoint
}

/** How Cobalt talks to a debug adapter. */
internal sealed interface DapTransport {
  /** The adapter reads DAP messages from its standard input. */
  data object Stdio : DapTransport

  /** Cobalt listens on 127.0.0.1, and the adapter connects to Cobalt. Cobalt adds `--client-addr=<host:port>` to the command. */
  data object Dial : DapTransport

  /** Cobalt starts the adapter, and the adapter listens on [endpoint]. */
  data class Listen(val endpoint: DapEndpoint) : DapTransport

  /** Cobalt starts js-debug behind `cobalt-dap-proxy.js`. The proxy prints its port on the first line of its output. */
  data class Proxied(val token: String) : DapTransport

  /** The adapter already runs and listens on [endpoint]. A child session of js-debug uses it. */
  data class Existing(val endpoint: DapEndpoint) : DapTransport
}

/** Everything that a debug session needs to start one adapter and send its launch or attach request. */
internal class DapLaunchSpec(
  val kind: DebugAdapterKind,
  val adapterCommand: List<String>,
  val transport: DapTransport,
  val request: DebugRequest,
  val arguments: Map<String, Any?>,
  val workingDirectory: String,
  val adapterEnvironment: Map<String, String> = emptyMap(),
) {
  /** A spec for a child session that js-debug asks for with a `startDebugging` request. */
  fun child(endpoint: DapEndpoint, request: DebugRequest, configuration: Map<String, Any?>): DapLaunchSpec =
    DapLaunchSpec(kind, emptyList(), DapTransport.Existing(endpoint), request, configuration, workingDirectory)
}

internal object DapLaunchSpecs {
  const val LOOPBACK: String = "127.0.0.1"
  const val UNIX_SOCKET_NAME: String = "js-debug.sock"
  private const val PROXY_TOKEN_VARIABLE = "COBALT_DAP_TOKEN"

  /** Finds the adapter and builds the launch or attach arguments. It can run processes, so call it off the EDT. */
  fun create(project: Project, options: CobaltDebugOptions, sessionName: String): DapLaunchSpec {
    val paths = CobaltDebugSettings.getInstance().state
    val workingDirectory = workingDirectory(project, options)
    return when (options.adapter) {
      DebugAdapterKind.DELVE -> {
        val delve = DebugToolLocator.delve(paths) ?: throw ExecutionException(CobaltDebugBundle.message("adapter.missing.delve"))
        DapLaunchSpec(
          DebugAdapterKind.DELVE, listOf(delve, "dap"), DapTransport.Dial,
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
        val foundNode = DebugToolLocator.node(paths) ?: throw ExecutionException(CobaltDebugBundle.message("adapter.missing.node"))
        val node = DebugToolLocator.realNode(foundNode, workingDirectory)
        val server = DebugToolLocator.jsDebugServer(paths)
                     ?: throw ExecutionException(CobaltDebugBundle.message("adapter.missing.jsDebug", DebugToolLocator.defaultJsDebugServer.toString()))
        val (address, transport, environment) = jsDebugAddress()
        DapLaunchSpec(
          DebugAdapterKind.JS_DEBUG, listOf(node) + address(server), transport,
          options.request, jsDebugArguments(options, sessionName, workingDirectory, node), workingDirectory, environment,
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
        listOf(runtimeOf(options, node), resolve(program, workingDirectory)) + arguments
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
    val program = resolve(options.program.orEmpty().trim(), workingDirectory)
    val initCommands = if (isRustBuild(program, workingDirectory)) DebugToolLocator.rustFormatterCommands() else emptyList()
    return when (options.request) {
      DebugRequest.LAUNCH -> linkedMapOf(
        "name" to sessionName,
        "program" to program,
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

  /** The runtime of a Node.js program: [CobaltDebugOptions.runtimeExecutable] as a path or found on the PATH, else [node]. */
  private fun runtimeOf(options: CobaltDebugOptions, node: String): String {
    val runtime = options.runtimeExecutable?.trim()?.takeIf { it.isNotEmpty() } ?: return node
    val asPath = File(runtime).takeIf { it.isAbsolute && it.canExecute() }?.path
    return asPath
           ?: PathEnvironmentVariableUtil.findInPath(runtime)?.path
           ?: throw ExecutionException(CobaltDebugBundle.message("run.error.runtime", runtime))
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
        "runtimeExecutable" to runtimeOf(options, node),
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

  /**
   * The Rust formatters need a `rustc` run, so only a Rust build gets them.
   * A build is a Rust build when the working directory or a folder above the program has a `Cargo.toml`.
   */
  private fun isRustBuild(program: String, workingDirectory: String): Boolean {
    val starts = listOfNotNull(File(workingDirectory), File(program).takeIf { program.isNotEmpty() }?.absoluteFile?.parentFile)
    return starts.any { start -> generateSequence(start) { it.parentFile }.any { File(it, "Cargo.toml").isFile } }
  }

  private fun resolve(program: String, workingDirectory: String): String {
    val file = File(program)
    return if (file.isAbsolute || program.isEmpty()) program else File(workingDirectory, program).path
  }

  private data class JsDebugAddress(
    val command: (server: String) -> List<String>,
    val transport: DapTransport,
    val environment: Map<String, String>,
  )

  /**
   * js-debug has no stdio mode. A Unix socket in a private folder keeps other users out.
   * Node.js on Windows has only named pipes there, so on Windows a proxy with a token stands in front of a pipe.
   */
  private fun jsDebugAddress(): JsDebugAddress {
    if (SystemInfo.isWindows) {
      val token = randomHex(32)
      val proxy = extractProxyScript().toString()
      val pipe = "\\\\.\\pipe\\cobalt-dap-${randomHex(16)}"
      return JsDebugAddress({ server -> listOf(proxy, server, pipe) }, DapTransport.Proxied(token), mapOf(PROXY_TOKEN_VARIABLE to token))
    }
    val folder = Files.createTempDirectory("cobalt-dap", PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")))
    val endpoint = DapEndpoint.UnixSocket(folder.resolve(UNIX_SOCKET_NAME))
    return JsDebugAddress({ server -> listOf(server, endpoint.path.toString()) }, DapTransport.Listen(endpoint), emptyMap())
  }

  private fun extractProxyScript(): Path {
    val folder = PathManager.getSystemDir().resolve("cobalt-debug")
    Files.createDirectories(folder)
    val script = folder.resolve("cobalt-dap-proxy.js")
    val stream = DapLaunchSpecs::class.java.classLoader.getResourceAsStream("dap/cobalt-dap-proxy.js")
                 ?: error("Missing bundled dap/cobalt-dap-proxy.js resource")
    stream.use { Files.copy(it, script, StandardCopyOption.REPLACE_EXISTING) }
    return script
  }

  private fun randomHex(bytes: Int): String = HexFormat.of().formatHex(ByteArray(bytes).also { SecureRandom().nextBytes(it) })
}
