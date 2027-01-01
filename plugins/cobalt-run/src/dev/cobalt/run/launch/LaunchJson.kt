package dev.cobalt.run.launch

import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import dev.cobalt.run.CobaltRunBundle
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString

/** The place of `launch.json` in a workspace folder, as in VS Code. */
internal const val LAUNCH_JSON_PATH = ".vscode/launch.json"

/** One entry of `configurations` in `launch.json`. [attributes] holds every property, `name`, `type` and `request` too. */
internal data class LaunchConfiguration(
  val name: String,
  val type: String,
  val request: String,
  val attributes: Map<String, Any?>,
  val folder: String,
) {
  fun string(key: String): String? = attributes[key] as? String

  fun strings(key: String): List<String> = when (val value = attributes[key]) {
    is List<*> -> value.map { it?.toString().orEmpty() }
    is String -> listOf(value)
    else -> emptyList()
  }

  fun stringMap(key: String): Map<String, String> =
    (attributes[key] as? Map<*, *>)?.entries?.associate { (k, v) -> k.toString() to v?.toString().orEmpty() }.orEmpty()

  fun boolean(key: String): Boolean = attributes[key] as? Boolean ?: false

  fun int(key: String): Int? = (attributes[key] as? Double)?.toInt() ?: (attributes[key] as? String)?.toIntOrNull()
}

/** The `launch.json` of one workspace folder. [error] is set when the file cannot be read, and then [configurations] is empty. */
internal data class LaunchFile(
  val folder: String,
  val file: String,
  val configurations: List<LaunchConfiguration>,
  val error: String?,
  val errorLine: Int = 1,
  val errorColumn: Int = 1,
)

internal object LaunchJson {
  /** Reads `.vscode/launch.json` of each folder in [folders]. A folder with no `launch.json` gives no entry. */
  @RequiresBackgroundThread
  fun read(folders: List<String>): List<LaunchFile> = folders.mapNotNull(::readFolder)

  private fun readFolder(folder: String): LaunchFile? {
    val file = try {
      Path.of(folder).resolve(LAUNCH_JSON_PATH)
    }
    catch (_: InvalidPathException) {
      return null
    }
    val path = file.invariantSeparatorsPathString
    val text = try {
      Files.readString(file, StandardCharsets.UTF_8)
    }
    catch (_: NoSuchFileException) {
      return null
    }
    catch (e: IOException) {
      return LaunchFile(folder, path, emptyList(), CobaltRunBundle.message("launch.error.read", e.message ?: e.javaClass.simpleName))
    }
    return parse(folder, path, text)
  }

  fun parse(folder: String, path: String, text: String): LaunchFile {
    val root = try {
      Jsonc.parse(text)
    }
    catch (e: JsoncException) {
      return LaunchFile(folder, path, emptyList(), CobaltRunBundle.message("launch.error.syntax", e.line, e.column, e.message.orEmpty()),
                        e.line, e.column)
    }
    val entries = (root as? Map<*, *>)?.get("configurations") as? List<*>
                  ?: return LaunchFile(folder, path, emptyList(), CobaltRunBundle.message("launch.error.no.configurations"))
    val configurations = entries.mapNotNull { entry ->
      val attributes = (entry as? Map<*, *>)?.entries?.associate { (k, v) -> k.toString() to v } ?: return@mapNotNull null
      val name = attributes["name"] as? String ?: return@mapNotNull null
      LaunchConfiguration(name, attributes["type"] as? String ?: "", attributes["request"] as? String ?: "launch", attributes, folder)
    }
    return LaunchFile(folder, path, configurations, null)
  }
}

/** The file open in the editor when the session starts. VS Code reads `${file}` and its relatives from it. */
internal data class VariableContext(val workspaceFolder: String, val currentFile: String?, val environment: Map<String, String> = System.getenv())

internal class UnknownVariableException(message: String) : Exception(message)

/** Replaces the VS Code variables in a `launch.json` value, such as `${workspaceFolder}` and `${env:HOME}`. */
internal object LaunchVariables {
  private val VARIABLE = Regex("""\$\{([^}]+)}""")

  /** Resolves every string in [value]: a string, a list or a map. Other values stay as they are. */
  fun resolve(value: Any?, context: VariableContext): Any? = when (value) {
    is String -> resolveString(value, context)
    is List<*> -> value.map { resolve(it, context) }
    is Map<*, *> -> value.entries.associate { (k, v) -> k.toString() to resolve(v, context) }
    else -> value
  }

  fun resolveString(value: String, context: VariableContext): String = VARIABLE.replace(value) { match ->
    val name = match.groupValues[1]
    variable(name, context) ?: throw UnknownVariableException(CobaltRunBundle.message("launch.error.variable", name))
  }

  private fun variable(name: String, context: VariableContext): String? {
    if (name.startsWith("env:")) return context.environment[name.removePrefix("env:")].orEmpty()
    val folder = context.workspaceFolder
    val file = context.currentFile
    return when (name) {
      "workspaceFolder", "workspaceRoot", "cwd" -> folder
      "workspaceFolderBasename" -> folder.substringAfterLast('/')
      "pathSeparator", "/" -> if (System.getProperty("os.name").startsWith("Windows")) "\\" else "/"
      "userHome" -> System.getProperty("user.home")
      "file" -> file ?: throw UnknownVariableException(CobaltRunBundle.message("launch.error.no.file", name))
      "fileDirname" -> file?.substringBeforeLast('/') ?: throw UnknownVariableException(CobaltRunBundle.message("launch.error.no.file", name))
      "fileBasename" -> file?.substringAfterLast('/') ?: throw UnknownVariableException(CobaltRunBundle.message("launch.error.no.file", name))
      "fileBasenameNoExtension" -> file?.substringAfterLast('/')?.substringBeforeLast('.')
                                   ?: throw UnknownVariableException(CobaltRunBundle.message("launch.error.no.file", name))
      "fileExtname" -> file?.substringAfterLast('/')?.let { base -> if ('.' in base) "." + base.substringAfterLast('.') else "" }
                       ?: throw UnknownVariableException(CobaltRunBundle.message("launch.error.no.file", name))
      "relativeFile" -> file?.removePrefix("$folder/") ?: throw UnknownVariableException(CobaltRunBundle.message("launch.error.no.file", name))
      "relativeFileDirname" -> file?.removePrefix("$folder/")?.substringBeforeLast('/', "")
                               ?: throw UnknownVariableException(CobaltRunBundle.message("launch.error.no.file", name))
      else -> null
    }
  }
}
