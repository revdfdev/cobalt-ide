package dev.cobalt.run

import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.util.execution.ParametersListUtil
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path

/** An action that a project file, the [manifest], makes possible. */
data class DetectedRunAction(
  val manifest: String,
  val label: String,
  val binary: String,
  val args: List<String>,
  val installHint: String,
) {
  val commandLine: String get() = ParametersListUtil.join(listOf(binary) + args)

  override fun toString(): String = label
}

object CobaltProjectDetector {
  internal val MANIFESTS = setOf("go.mod", "Cargo.toml", "rebar.config", "package.json", "dune-project", "CMakeLists.txt", "Makefile")

  fun workspaceDirs(project: Project): List<String> {
    val seen = LinkedHashSet<String>()
    for (module in ModuleManager.getInstance(project).modules) {
      for (root in ModuleRootManager.getInstance(module).contentRoots) {
        seen.add(root.path)
      }
    }
    if (seen.isEmpty()) {
      project.basePath?.let(seen::add)
    }
    return seen.toList()
  }

  fun detectActions(dirPath: String): List<DetectedRunAction> {
    val dir = runCatching { Path.of(dirPath) }.getOrNull() ?: return emptyList()
    if (!Files.isDirectory(dir)) return emptyList()
    val actions = mutableListOf<DetectedRunAction>()

    if (Files.exists(dir.resolve("go.mod"))) {
      val hint = "Install Go from https://go.dev/dl/"
      actions += DetectedRunAction("go.mod", "Go: Run", "go", listOf("run", "."), hint)
      actions += DetectedRunAction("go.mod", "Go: Build", "go", listOf("build", "./..."), hint)
      actions += DetectedRunAction("go.mod", "Go: Test", "go", listOf("test", "./..."), hint)
      actions += DetectedRunAction("go.mod", "Go: Tidy", "go", listOf("mod", "tidy"), hint)
    }

    if (Files.exists(dir.resolve("Cargo.toml"))) {
      val hint = "Install Rust from https://rustup.rs/"
      actions += DetectedRunAction("Cargo.toml", "Rust: Run", "cargo", listOf("run"), hint)
      actions += DetectedRunAction("Cargo.toml", "Rust: Build", "cargo", listOf("build"), hint)
      actions += DetectedRunAction("Cargo.toml", "Rust: Test", "cargo", listOf("test"), hint)
      actions += DetectedRunAction("Cargo.toml", "Rust: Check", "cargo", listOf("check"), hint)
      actions += DetectedRunAction("Cargo.toml", "Rust: Clippy", "cargo", listOf("clippy"), hint)
    }

    if (Files.exists(dir.resolve("rebar.config"))) {
      val hint = "Install rebar3 from https://rebar3.org/"
      actions += DetectedRunAction("rebar.config", "Erlang: Compile", "rebar3", listOf("compile"), hint)
      actions += DetectedRunAction("rebar.config", "Erlang: EUnit", "rebar3", listOf("eunit"), hint)
      actions += DetectedRunAction("rebar.config", "Erlang: CT", "rebar3", listOf("ct"), hint)
    }

    val packageJson = dir.resolve("package.json")
    if (Files.exists(packageJson)) {
      val pm = when {
        Files.exists(dir.resolve("pnpm-lock.yaml")) -> "pnpm"
        Files.exists(dir.resolve("yarn.lock")) -> "yarn"
        Files.exists(dir.resolve("bun.lock")) || Files.exists(dir.resolve("bun.lockb")) -> "bun"
        else -> "npm"
      }
      val hint = "Install Node.js from https://nodejs.org/ (or $pm)."
      val content = runCatching { Files.readString(packageJson, StandardCharsets.UTF_8) }.getOrDefault("")
      val labelPrefix = detectJsFramework(content)
      val scripts = parsePackageScripts(content)
      if (scripts.isEmpty()) {
        actions += DetectedRunAction("package.json", "$labelPrefix: Install", pm, listOf("install"), hint)
      } else {
        val preferred = listOf("dev", "start:dev", "start", "build", "test", "lint")
        val ordered = preferred.filter { it in scripts } + scripts.filter { it !in preferred }
        for (script in ordered.take(12)) {
          val cmdArgs = if (pm == "yarn") listOf(script) else listOf("run", script)
          actions += DetectedRunAction("package.json", "$labelPrefix: $script", pm, cmdArgs, hint)
        }
      }
    }

    if (Files.exists(dir.resolve("dune-project"))) {
      val hint = "Install opam and dune: opam install dune"
      actions += DetectedRunAction("dune-project", "OCaml: Build", "dune", listOf("build"), hint)
      actions += DetectedRunAction("dune-project", "OCaml: Test", "dune", listOf("test"), hint)
    }

    if (Files.exists(dir.resolve("CMakeLists.txt"))) {
      val hint = "Install CMake from https://cmake.org/download/"
      actions += DetectedRunAction("CMakeLists.txt", "CMake: Configure", "cmake", listOf("-B", "build"), hint)
      actions += DetectedRunAction("CMakeLists.txt", "CMake: Build", "cmake", listOf("--build", "build"), hint)
      actions += DetectedRunAction("CMakeLists.txt", "CMake: Test", "ctest", listOf("--test-dir", "build"), hint)
    } else if (Files.exists(dir.resolve("Makefile"))) {
      val hint = "Install make using your system package manager."
      actions += DetectedRunAction("Makefile", "Make: Build", "make", emptyList(), hint)
      actions += DetectedRunAction("Makefile", "Make: Test", "make", listOf("test"), hint)
      actions += DetectedRunAction("Makefile", "Make: Clean", "make", listOf("clean"), hint)
    }

    return actions
  }

  /** Returns the most useful action for each project file in the directory. */
  fun detectMainActions(dirPath: String): List<DetectedRunAction> = detectActions(dirPath).distinctBy { it.manifest }

  fun findBinary(name: String): String? = PathEnvironmentVariableUtil.findFirst(name)?.toString()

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
