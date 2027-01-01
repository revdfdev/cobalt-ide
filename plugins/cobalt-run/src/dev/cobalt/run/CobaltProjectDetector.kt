package dev.cobalt.run

import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import com.intellij.util.concurrency.annotations.RequiresReadLock
import com.intellij.util.execution.ParametersListUtil
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.DirectoryIteratorException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString

/** A monorepo keeps its projects in subfolders, such as `rust/` or `services/api/`. The search goes this deep below a workspace folder. */
private const val MAX_SEARCH_DEPTH = 3
private const val MAX_RUN_DIRS = 50
private const val MAX_VISITED_DIRS = 2000
private const val MAX_SCRIPTS = 12
private const val MAX_MAKE_TARGETS = 12

/** Folders that hold build output or downloaded packages, not a project of the user. */
private val SKIPPED_DIRS = setOf("node_modules", "target", "build", "dist", "out", "vendor", "venv", "__pycache__", "_build", "_opam")

private val MAKE_TARGET = Regex("""^([A-Za-z0-9][A-Za-z0-9_.-]*)\s*:(?!=)""", RegexOption.MULTILINE)

/** A command that the file [source] makes possible, such as `cargo run` for `Cargo.toml`. */
data class DetectedRunAction(
  val source: String,
  val label: String,
  val binary: String,
  val args: List<String>,
  val installHint: String,
) {
  val commandLine: String get() = ParametersListUtil.join(listOf(binary) + args)

  override fun toString(): String = label
}

/** A [action] to run in [directory]. [displayDirectory] is the directory as the user sees it, from the workspace folder name. */
data class RunTarget(val directory: String, val displayDirectory: String, val action: DetectedRunAction)

object CobaltProjectDetector {
  /** The content roots of the project. The list is empty for a workspace with no folder. */
  @RequiresReadLock
  fun workspaceDirs(project: Project): List<String> =
    ProjectRootManager.getInstance(project).contentRoots.map { it.path }.distinct()

  /**
   * Returns the targets of [roots] and of the directories up to [MAX_SEARCH_DEPTH] levels below them.
   * The search skips hidden folders, [SKIPPED_DIRS] and links. It stops after [MAX_RUN_DIRS] directories with a target,
   * or after [MAX_VISITED_DIRS] directories.
   */
  @RequiresBackgroundThread
  fun findTargets(roots: List<String>): List<RunTarget> {
    val targets = mutableListOf<RunTarget>()
    val seenDirs = HashSet<Path>()
    var runDirs = 0
    var visited = 0
    for (rootPath in roots) {
      val root = toPath(rootPath) ?: continue
      val base = root.parent ?: root
      val queue = ArrayDeque<Pair<Path, Int>>()
      queue.add(root to 0)
      while (queue.isNotEmpty() && runDirs < MAX_RUN_DIRS && visited < MAX_VISITED_DIRS) {
        val (dir, depth) = queue.removeFirst()
        if (!seenDirs.add(dir)) continue
        visited++
        val actions = detectActions(dir)
        if (actions.isNotEmpty()) {
          runDirs++
          val directory = dir.invariantSeparatorsPathString
          val display = base.relativize(dir).invariantSeparatorsPathString.ifEmpty { directory }
          actions.mapTo(targets) { RunTarget(directory, display, it) }
        }
        if (depth < MAX_SEARCH_DEPTH) {
          childDirs(dir).mapTo(queue) { it to depth + 1 }
        }
      }
    }
    return targets
  }

  fun detectActions(dir: Path): List<DetectedRunAction> {
    val files = listFiles(dir)
    if (files.isEmpty()) return emptyList()
    val actions = mutableListOf<DetectedRunAction>()

    if ("go.mod" in files) {
      val hint = CobaltRunBundle.message("hint.go")
      actions += DetectedRunAction("go.mod", "Go: Run", "go", listOf("run", "."), hint)
      actions += DetectedRunAction("go.mod", "Go: Build", "go", listOf("build", "./..."), hint)
      actions += DetectedRunAction("go.mod", "Go: Test", "go", listOf("test", "./..."), hint)
    }
    else if ("main.go" in files) {
      actions += DetectedRunAction("main.go", "Go: Run main.go", "go", listOf("run", "main.go"), CobaltRunBundle.message("hint.go"))
    }

    if ("Cargo.toml" in files) {
      val hint = CobaltRunBundle.message("hint.rust")
      actions += DetectedRunAction("Cargo.toml", "Rust: Run", "cargo", listOf("run"), hint)
      actions += DetectedRunAction("Cargo.toml", "Rust: Build", "cargo", listOf("build"), hint)
      actions += DetectedRunAction("Cargo.toml", "Rust: Test", "cargo", listOf("test"), hint)
      actions += DetectedRunAction("Cargo.toml", "Rust: Check", "cargo", listOf("check"), hint)
      actions += DetectedRunAction("Cargo.toml", "Rust: Clippy", "cargo", listOf("clippy"), hint)
    }

    if ("rebar.config" in files) {
      val hint = CobaltRunBundle.message("hint.erlang")
      actions += DetectedRunAction("rebar.config", "Erlang: Compile", "rebar3", listOf("compile"), hint)
      actions += DetectedRunAction("rebar.config", "Erlang: Shell", "rebar3", listOf("shell"), hint)
      actions += DetectedRunAction("rebar.config", "Erlang: EUnit", "rebar3", listOf("eunit"), hint)
    }

    if ("package.json" in files) {
      actions += nodeActions(dir, files)
    }
    else {
      listOf("main.js", "index.js").firstOrNull { it in files }?.let { file ->
        actions += DetectedRunAction(file, "Node: Run $file", "node", listOf(file), CobaltRunBundle.message("hint.node", "node"))
      }
      listOf("main.ts", "index.ts").firstOrNull { it in files }?.let { file ->
        actions += typeScriptAction(file)
      }
    }

    if ("dune-project" in files) {
      val hint = CobaltRunBundle.message("hint.ocaml")
      actions += DetectedRunAction("dune-project", "OCaml: Build", "dune", listOf("build"), hint)
      actions += DetectedRunAction("dune-project", "OCaml: Test", "dune", listOf("test"), hint)
    }

    if ("CMakeLists.txt" in files) {
      val hint = CobaltRunBundle.message("hint.cmake")
      actions += DetectedRunAction("CMakeLists.txt", "CMake: Configure", "cmake", listOf("-B", "build"), hint)
      actions += DetectedRunAction("CMakeLists.txt", "CMake: Build", "cmake", listOf("--build", "build"), hint)
      actions += DetectedRunAction("CMakeLists.txt", "CMake: Test", "ctest", listOf("--test-dir", "build"), hint)
    }

    val makefile = listOf("Makefile", "makefile", "GNUmakefile").firstOrNull { it in files }
    if (makefile != null) {
      val hint = CobaltRunBundle.message("hint.make")
      actions += DetectedRunAction(makefile, "Make", "make", emptyList(), hint)
      for (target in makeTargets(dir.resolve(makefile))) {
        actions += DetectedRunAction(makefile, "Make: $target", "make", listOf(target), hint)
      }
    }

    listOf("main.py", "__main__.py", "app.py").firstOrNull { it in files }?.let { file ->
      val python = if (SystemInfo.isWindows) "python" else "python3"
      actions += DetectedRunAction(file, "Python: Run $file", python, listOf(file), CobaltRunBundle.message("hint.python"))
    }

    val shell = if (SystemInfo.isWindows) "bash" else "sh"
    for (script in files.filter { it.endsWith(".sh") }.sorted().take(MAX_SCRIPTS)) {
      val interpreter = if (isBashScript(dir.resolve(script))) "bash" else shell
      actions += DetectedRunAction(script, "Script: $script", interpreter, listOf(script), CobaltRunBundle.message("hint.shell", interpreter))
    }

    return actions
  }

  /**
   * Node.js 23.6 and later run a TypeScript file, and an older Node.js gives an error.
   * So the action uses tsx or Bun when it is on `PATH`, and else Node.js. The user can change the runner in the configuration.
   */
  private fun typeScriptAction(file: String): DetectedRunAction {
    val runner = listOf("tsx", "bun").firstOrNull { findBinary(it) != null } ?: "node"
    return DetectedRunAction(file, "TypeScript: Run $file", runner, listOf(file), CobaltRunBundle.message("hint.typescript", runner))
  }

  fun findBinary(name: String): String? = PathEnvironmentVariableUtil.findFirst(name)?.toString()

  private fun nodeActions(dir: Path, files: Set<String>): List<DetectedRunAction> {
    val packageManager = when {
      "pnpm-lock.yaml" in files -> "pnpm"
      "yarn.lock" in files -> "yarn"
      "bun.lock" in files || "bun.lockb" in files -> "bun"
      else -> "npm"
    }
    val hint = CobaltRunBundle.message("hint.node", packageManager)
    val content = readText(dir.resolve("package.json"))
    val labelPrefix = detectJsFramework(content)
    val scripts = parsePackageScripts(content)
    if (scripts.isEmpty()) {
      return listOf(DetectedRunAction("package.json", "$labelPrefix: Install", packageManager, listOf("install"), hint))
    }
    val preferred = listOf("dev", "start:dev", "start", "build", "test", "lint")
    val ordered = preferred.filter { it in scripts } + scripts.filter { it !in preferred }
    return ordered.take(MAX_SCRIPTS).map { script ->
      val args = if (packageManager == "yarn") listOf(script) else listOf("run", script)
      DetectedRunAction("package.json", "$labelPrefix: $script", packageManager, args, hint)
    }
  }

  /** The named targets of a Makefile, without pattern rules, special targets and variable assignments. */
  private fun makeTargets(makefile: Path): List<String> =
    MAKE_TARGET.findAll(readText(makefile)).map { it.groupValues[1] }.distinct().take(MAX_MAKE_TARGETS).toList()

  private fun isBashScript(script: Path): Boolean = readText(script).lineSequence().firstOrNull()?.let { "bash" in it } == true

  private fun listFiles(dir: Path): Set<String> = try {
    Files.newDirectoryStream(dir) { Files.isRegularFile(it) }.use { stream -> stream.mapTo(HashSet()) { it.fileName.toString() } }
  }
  // The user cannot read this folder, or it is gone. It has no targets.
  catch (_: IOException) {
    emptySet()
  }
  catch (_: DirectoryIteratorException) {
    emptySet()
  }

  private fun childDirs(dir: Path): List<Path> = try {
    Files.newDirectoryStream(dir) { child ->
      val name = child.fileName.toString()
      !name.startsWith(".") && name !in SKIPPED_DIRS && Files.isDirectory(child, LinkOption.NOFOLLOW_LINKS)
    }.use { stream -> stream.sortedBy { it.fileName.toString() } }
  }
  catch (_: IOException) {
    emptyList()
  }
  catch (_: DirectoryIteratorException) {
    emptyList()
  }

  private fun readText(file: Path): String = try {
    Files.readString(file, StandardCharsets.UTF_8)
  }
  catch (_: IOException) {
    ""
  }

  private fun toPath(path: String): Path? = try {
    Path.of(path)
  }
  catch (_: InvalidPathException) {
    null
  }

  private fun detectJsFramework(packageJson: String): String = when {
    packageJson.contains("\"@nestjs/core\"") -> "NestJS"
    packageJson.contains("\"next\"") -> "Next.js"
    packageJson.contains("\"express\"") -> "Express"
    packageJson.contains("\"svelte\"") -> "Svelte"
    packageJson.contains("\"vue\"") -> "Vue"
    packageJson.contains("\"vite\"") -> "Vite"
    packageJson.contains("\"react\"") -> "React"
    else -> "Node"
  }

  private fun parsePackageScripts(json: String): List<String> {
    val startMatch = Regex(""""scripts"\s*:\s*\{""").find(json) ?: return emptyList()
    var i = startMatch.range.last + 1
    var depth = 1
    val start = i
    while (i < json.length && depth > 0) {
      when (json[i]) {
        '{' -> depth++
        '}' -> depth--
      }
      i++
    }
    if (depth != 0) return emptyList()
    val block = json.substring(start, i - 1)
    return Regex(""""([^"]+)"\s*:""").findAll(block).map { it.groupValues[1] }.toList()
  }
}

/** The workspace folders as VS Code sees them: the content roots that no other content root contains. */
internal object CobaltWorkspaceFolders {
  @RequiresReadLock
  fun topLevel(project: Project): List<String> {
    val roots = ProjectRootManager.getInstance(project).contentRoots
    return roots.filter { root -> roots.none { other -> VfsUtilCore.isAncestor(other, root, true) } }.map { it.path }
  }
}
