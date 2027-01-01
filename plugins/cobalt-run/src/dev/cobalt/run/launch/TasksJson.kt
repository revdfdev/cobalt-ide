package dev.cobalt.run.launch

import com.intellij.execution.CommandLineUtil
import com.intellij.openapi.util.SystemInfo
import dev.cobalt.run.CobaltRunBundle
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path

internal const val TASKS_JSON_PATH = ".vscode/tasks.json"

/** The `preLaunchTask` value that names the default build task of `tasks.json`. */
private const val DEFAULT_BUILD_TASK = "\${defaultBuildTask}"

/** One command of a `tasks.json` task, ready to run. */
internal data class TaskCommand(val label: String, val command: List<String>, val directory: String, val environment: Map<String, String>)

/**
 * Reads the tasks of `.vscode/tasks.json` in the VS Code format, version 2.0.0.
 * Cobalt runs the task types `shell` and `process`, and `dependsOn` in the order of the list.
 * The options `cwd` and `env` and the `linux`, `osx` and `windows` overrides apply as in VS Code.
 */
internal object TasksJson {
  /** The commands for the task [label]: the `dependsOn` tasks first, then the task itself. */
  fun commands(folder: String, label: String, context: VariableContext): List<TaskCommand> {
    val path = Path.of(folder, TASKS_JSON_PATH)
    val root = read(path, label)
    val tasks = (root["tasks"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>().map { withPlatform(it) }
    val result = mutableListOf<TaskCommand>()
    collect(label, tasks, globalOptions(root), folder, context, ArrayDeque(), result)
    return result
  }

  private fun read(path: Path, label: String): Map<*, *> {
    val text = try {
      Files.readString(path)
    }
    catch (_: NoSuchFileException) {
      throw LaunchException(CobaltRunBundle.message("task.error.no.file", label, path.toString()))
    }
    catch (e: IOException) {
      throw LaunchException(CobaltRunBundle.message("task.error.read", path.toString(), e.message ?: e.javaClass.simpleName))
    }
    val root = try {
      Jsonc.parse(text)
    }
    catch (e: JsoncException) {
      throw LaunchException(CobaltRunBundle.message("task.error.syntax", path.toString(), e.line, e.message.orEmpty()))
    }
    return root as? Map<*, *> ?: throw LaunchException(CobaltRunBundle.message("task.error.no.tasks", path.toString()))
  }

  private fun collect(
    label: String,
    tasks: List<Map<*, *>>,
    global: Map<*, *>,
    folder: String,
    context: VariableContext,
    stack: ArrayDeque<String>,
    result: MutableList<TaskCommand>,
  ) {
    if (label in stack) {
      throw LaunchException(CobaltRunBundle.message("task.error.cycle", (stack + label).joinToString(" → ")))
    }
    val task = find(label, tasks) ?: throw LaunchException(CobaltRunBundle.message("task.error.not.found", label))
    val name = task["label"] as? String ?: label
    stack.addLast(label)
    for (dependency in dependencies(task)) {
      collect(dependency, tasks, global, folder, context, stack, result)
    }
    stack.removeLast()
    if (task["command"] != null) {
      result.add(command(name, task, global, folder, context))
    }
  }

  private fun find(label: String, tasks: List<Map<*, *>>): Map<*, *>? {
    if (label != DEFAULT_BUILD_TASK) return tasks.firstOrNull { it["label"] == label }
    return tasks.firstOrNull { task ->
      val group = task["group"] as? Map<*, *>
      group?.get("kind") == "build" && group["isDefault"] == true
    } ?: throw LaunchException(CobaltRunBundle.message("task.error.no.default.build"))
  }

  private fun dependencies(task: Map<*, *>): List<String> = when (val value = task["dependsOn"]) {
    null -> emptyList()
    is String -> listOf(value)
    is List<*> -> value.map { it as? String ?: throw LaunchException(CobaltRunBundle.message("task.error.depends.on", task["label"].toString())) }
    else -> throw LaunchException(CobaltRunBundle.message("task.error.depends.on", task["label"].toString()))
  }

  private fun command(label: String, rawTask: Map<*, *>, global: Map<*, *>, folder: String, context: VariableContext): TaskCommand {
    if (rawTask["isBackground"] == true) {
      throw LaunchException(CobaltRunBundle.message("task.error.background", label))
    }
    val task = try {
      LaunchVariables.resolve(rawTask, context) as Map<*, *>
    }
    catch (e: UnknownVariableException) {
      throw LaunchException(CobaltRunBundle.message("task.error.variable", label, e.message.orEmpty()))
    }
    val options = LinkedHashMap<Any?, Any?>(global).apply { putAll(task["options"] as? Map<*, *> ?: emptyMap<Any, Any>()) }
    val command = argument(task["command"]) ?: throw LaunchException(CobaltRunBundle.message("task.error.command", label))
    val args = (task["args"] as? List<*>).orEmpty().map { argument(it) ?: throw LaunchException(CobaltRunBundle.message("task.error.args", label)) }
    val commandLine = when (val type = task["type"] as? String) {
      "shell" -> shellCommand(command, args, options)
      "process" -> listOf(command) + args
      else -> throw LaunchException(CobaltRunBundle.message("task.error.type", label, type.toString()))
    }
    val directory = (options["cwd"] as? String)?.let { cwd -> Path.of(folder).resolve(cwd).normalize().toString() } ?: folder
    val environment = (options["env"] as? Map<*, *>).orEmpty().entries.associate { (key, value) -> key.toString() to value?.toString().orEmpty() }
    return TaskCommand(label, commandLine, directory, environment)
  }

  /** An argument is a string, or an object with a `value` and a `quoting` that Cobalt does not change. */
  private fun argument(value: Any?): String? = when (value) {
    is String -> value
    is Map<*, *> -> value["value"] as? String
    else -> null
  }

  /** VS Code runs a shell task in the shell of the terminal. Cobalt uses `options.shell`, else `$SHELL`, else `/bin/sh`. */
  private fun shellCommand(command: String, args: List<String>, options: Map<*, *>): List<String> {
    val shell = options["shell"] as? Map<*, *>
    val executable = shell?.get("executable") as? String
    val shellArgs = (shell?.get("args") as? List<*>)?.map { it.toString() }
    if (SystemInfo.isWindows) {
      val line = (listOf(command) + args.map(::windowsQuote)).joinToString(" ")
      return listOf(executable ?: "cmd.exe") + (shellArgs ?: listOf("/d", "/s", "/c")) + line
    }
    val line = (listOf(command) + args.map(CommandLineUtil::posixQuote)).joinToString(" ")
    return listOf(executable ?: System.getenv("SHELL")?.takeIf { it.isNotBlank() } ?: "/bin/sh") + (shellArgs ?: listOf("-c")) + line
  }

  private fun windowsQuote(argument: String): String =
    if (argument.isEmpty() || argument.any { it.isWhitespace() || it == '"' }) "\"" + argument.replace("\"", "\\\"") + "\"" else argument

  private fun globalOptions(root: Map<*, *>): Map<*, *> = withPlatform(root)["options"] as? Map<*, *> ?: emptyMap<Any, Any>()

  /** Applies the `linux`, `osx` or `windows` object of [task] over its own properties. */
  private fun withPlatform(task: Map<*, *>): Map<*, *> {
    val key = when {
      SystemInfo.isWindows -> "windows"
      SystemInfo.isMac -> "osx"
      else -> "linux"
    }
    val platform = task[key] as? Map<*, *> ?: return task
    return LinkedHashMap<Any?, Any?>(task).apply { putAll(platform) }
  }
}
