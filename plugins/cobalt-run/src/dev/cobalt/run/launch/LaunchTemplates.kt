package dev.cobalt.run.launch

import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.vfs.VirtualFile
import dev.cobalt.run.CobaltRunBundle
import dev.cobalt.run.RunTarget
import java.nio.file.Files
import java.nio.file.Path

private val GO_PACKAGE_MAIN = Regex("""^package\s+main\b""", RegexOption.MULTILINE)
private val CARGO_PACKAGE_NAME = Regex("""^\s*name\s*=\s*"([^"]+)"""", RegexOption.MULTILINE)
private val SCRIPT_EXTENSIONS = setOf("js", "mjs", "cjs", "ts", "mts", "cts")
private val C_EXTENSIONS = setOf("c")
private val CPP_EXTENSIONS = setOf("cpp", "cc", "cxx")

/** The configurations that Cobalt makes for VS Code's Run and Debug button and for "create a launch.json file". */
internal object LaunchTemplates {
  /**
   * A debug configuration for [file], the file open in the editor, or `null` when Cobalt cannot debug it.
   * [workspaceFolder] is the workspace folder that holds the file.
   */
  fun forFile(file: VirtualFile, workspaceFolder: String): LaunchConfiguration? {
    val path = file.path
    val directory = file.parent?.path ?: return null
    val extension = file.extension?.lowercase() ?: return null
    val attributes: Map<String, Any?> = when (extension) {
      "go" -> when {
        file.name.endsWith("_test.go") -> go("test", directory)
        GO_PACKAGE_MAIN.containsMatchIn(readText(path)) -> go("debug", directory)
        else -> return null
      }
      "rs" -> rust(path) ?: return null
      in SCRIPT_EXTENSIONS -> mapOf("type" to "node", "request" to "launch", "program" to path, "cwd" to directory)
      in C_EXTENSIONS, in CPP_EXTENSIONS -> {
        val compiler = if (extension in C_EXTENSIONS) "cc" else "c++"
        val output = Path.of(System.getProperty("java.io.tmpdir"), "cobalt-debug-" + file.nameWithoutExtension + if (SystemInfo.isWindows) ".exe" else "")
        mapOf("type" to "cppdbg", "request" to "launch", "MIMode" to if (SystemInfo.isMac) "lldb" else "gdb", "cwd" to directory,
              COMPILE_KEY to mapOf("compiler" to compiler, "file" to path, "output" to output.toString()))
      }
      else -> return null
    }
    val name = CobaltRunBundle.message("launch.template.debug.file", file.name)
    return LaunchConfiguration(name, attributes["type"] as String, "launch", attributes + ("name" to name), workspaceFolder)
  }

  /** The text of a new `launch.json` with one configuration for each debuggable target in [targets]. */
  fun launchJson(workspaceFolder: String, targets: List<RunTarget>): String {
    val configurations = targets
      .filter { it.directory == workspaceFolder || it.directory.startsWith("$workspaceFolder/") }
      .mapNotNull { target -> forTarget(workspaceFolder, target) }
      .distinctBy { it["name"] }
    return JsonWriter.write(linkedMapOf("version" to "0.2.0", "configurations" to configurations)) + "\n"
  }

  private fun forTarget(workspaceFolder: String, target: RunTarget): Map<String, Any?>? {
    val relative = target.directory.removePrefix(workspaceFolder).removePrefix("/")
    val folder = if (relative.isEmpty()) "\${workspaceFolder}" else "\${workspaceFolder}/$relative"
    val action = target.action
    return when {
      action.binary == "go" && action.args.take(2) == listOf("run", ".") ->
        linkedMapOf("name" to "Go: Debug ${target.displayDirectory}", "type" to "go", "request" to "launch", "mode" to "debug", "program" to folder)
      action.binary == "go" && action.args.firstOrNull() == "test" ->
        linkedMapOf("name" to "Go: Test ${target.displayDirectory}", "type" to "go", "request" to "launch", "mode" to "test", "program" to folder)
      action.binary == "cargo" && action.args == listOf("run") ->
        linkedMapOf("name" to "Rust: Debug ${target.displayDirectory}", "type" to "lldb", "request" to "launch",
                    "cargo" to linkedMapOf("args" to listOf("build")), "cwd" to folder)
      action.binary == "cargo" && action.args == listOf("test") ->
        linkedMapOf("name" to "Rust: Test ${target.displayDirectory}", "type" to "lldb", "request" to "launch",
                    "cargo" to linkedMapOf("args" to listOf("test", "--no-run")), "cwd" to folder)
      action.binary in setOf("node", "tsx", "bun") && action.args.size == 1 ->
        linkedMapOf("name" to "Node: Debug ${action.args.first()}", "type" to "node", "request" to "launch",
                    "program" to "$folder/${action.args.first()}", "cwd" to folder)
      else -> null
    }
  }

  private fun go(mode: String, directory: String): Map<String, Any?> =
    mapOf("type" to "go", "request" to "launch", "mode" to mode, "program" to directory, "cwd" to directory)

  /** A Rust file of a Cargo package: the binary of `src/main.rs` or `src/bin/`, and the tests of any other file. */
  private fun rust(path: String): Map<String, Any?>? {
    val crate = generateSequence(Path.of(path).parent) { it.parent }.firstOrNull { Files.isRegularFile(it.resolve("Cargo.toml")) } ?: return null
    val relative = crate.relativize(Path.of(path)).toString().replace('\\', '/')
    val args = when {
      relative == "src/main.rs" -> {
        val name = CARGO_PACKAGE_NAME.find(readText(crate.resolve("Cargo.toml").toString()))?.groupValues?.get(1)
        if (name != null) listOf("build", "--bin=$name") else listOf("build")
      }
      relative.startsWith("src/bin/") -> listOf("build", "--bin=" + relative.removePrefix("src/bin/").removeSuffix("/main.rs").removeSuffix(".rs"))
      relative.startsWith("examples/") -> listOf("build", "--example=" + relative.removePrefix("examples/").removeSuffix("/main.rs").removeSuffix(".rs"))
      else -> listOf("test", "--no-run", "--lib")
    }
    return mapOf("type" to "lldb", "request" to "launch", "cargo" to mapOf("args" to args), "cwd" to crate.toString())
  }

  private fun readText(path: String): String = runCatching { Files.readString(Path.of(path)) }.getOrDefault("")
}

/** Writes JSON with an indent of two spaces, as VS Code writes `launch.json`. */
internal object JsonWriter {
  fun write(value: Any?): String = StringBuilder().also { append(it, value, "") }.toString()

  private fun append(out: StringBuilder, value: Any?, indent: String) {
    when (value) {
      null -> out.append("null")
      is String -> appendString(out, value)
      is Boolean, is Int, is Long -> out.append(value)
      is Double -> out.append(if (value % 1.0 == 0.0) value.toLong().toString() else value.toString())
      is Map<*, *> -> {
        if (value.isEmpty()) {
          out.append("{}")
          return
        }
        out.append("{\n")
        value.entries.forEachIndexed { index, (key, item) ->
          out.append(indent).append("  ")
          appendString(out, key.toString())
          out.append(": ")
          append(out, item, "$indent  ")
          out.append(if (index < value.size - 1) ",\n" else "\n")
        }
        out.append(indent).append("}")
      }
      is List<*> -> {
        if (value.isEmpty()) {
          out.append("[]")
          return
        }
        out.append("[\n")
        value.forEachIndexed { index, item ->
          out.append(indent).append("  ")
          append(out, item, "$indent  ")
          out.append(if (index < value.size - 1) ",\n" else "\n")
        }
        out.append(indent).append("]")
      }
      else -> appendString(out, value.toString())
    }
  }

  private fun appendString(out: StringBuilder, value: String) {
    out.append('"')
    for (char in value) {
      when (char) {
        '"' -> out.append("\\\"")
        '\\' -> out.append("\\\\")
        '\n' -> out.append("\\n")
        '\r' -> out.append("\\r")
        '\t' -> out.append("\\t")
        else -> if (char < ' ') out.append("\\u%04x".format(char.code)) else out.append(char)
      }
    }
    out.append('"')
  }
}
