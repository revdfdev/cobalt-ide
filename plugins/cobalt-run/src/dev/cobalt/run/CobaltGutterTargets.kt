package dev.cobalt.run

import com.intellij.execution.lineMarker.RunLineMarkerContributor
import com.intellij.icons.AllIcons
import com.intellij.openapi.editor.Document
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiWhiteSpace
import dev.cobalt.run.launch.CargoCrate
import java.nio.file.Path

private val GO_FUNC = Regex("""^func\s+(main|Test\w*|Benchmark\w*|Example\w*)\s*\(""")
private val GO_PACKAGE_MAIN = Regex("""^package\s+main\b""", RegexOption.MULTILINE)
private val RUST_FN = Regex("""^\s*(?:pub(?:\([^)]*\))?\s+)?(?:async\s+)?fn\s+(\w+)\s*[(<]""")
private val RUST_TEST_ATTRIBUTE = Regex("""^\s*#\[(?:\w+::)*test\b""")
private val RUST_INLINE_MOD = Regex("""^\s*(?:pub(?:\([^)]*\))?\s+)?mod\s+(\w+)\s*\{""")
private const val MAX_ATTRIBUTE_LINES = 5

/** The `main` functions and the tests that a gutter icon runs, found from the text of one line of a Go or Rust file. */
internal object CobaltGutterTargets {
  /** The target of the line that holds [element], or `null` when the line declares no `main` function and no test. */
  fun find(element: PsiElement): RunTarget? {
    val file = element.containingFile ?: return null
    val virtualFile = file.virtualFile?.takeIf { it.isInLocalFileSystem } ?: return null
    val document = PsiDocumentManager.getInstance(file.project).getDocument(file) ?: return null
    val offset = element.textRange.startOffset
    if (offset > document.textLength) return null
    val line = document.getLineNumber(offset)
    return when (virtualFile.extension) {
      "go" -> goTarget(virtualFile, document, line)
      "rs" -> rustTarget(virtualFile, document, line)
      else -> null
    }
  }

  private fun goTarget(file: VirtualFile, document: Document, line: Int): RunTarget? {
    val name = GO_FUNC.find(lineText(document, line))?.groupValues?.get(1) ?: return null
    val directory = file.parent ?: return null
    val hint = CobaltRunBundle.message("hint.go")
    val action = when {
      name == "main" -> {
        if (!GO_PACKAGE_MAIN.containsMatchIn(document.charsSequence)) return null
        DetectedRunAction(file.name, "Go: Run ${directory.name}", "go", listOf("run", "."), hint)
      }
      !file.name.endsWith("_test.go") -> return null
      name.startsWith("Benchmark") -> DetectedRunAction(file.name, "Go: Bench $name", "go", listOf("test", "-run", "^$", "-bench", "^$name$", "."), hint)
      else -> DetectedRunAction(file.name, "Go: Test $name", "go", listOf("test", "-run", "^$name$", "."), hint)
    }
    return RunTarget(directory.path, directory.name, action)
  }

  private fun rustTarget(file: VirtualFile, document: Document, line: Int): RunTarget? {
    val name = RUST_FN.find(lineText(document, line))?.groupValues?.get(1) ?: return null
    val crate = findCargoDirectory(file) ?: return null
    val hint = CobaltRunBundle.message("hint.rust")
    val relative = file.path.removePrefix(crate.path).removePrefix("/")
    val action = when {
      hasTestAttribute(document, line) -> DetectedRunAction(file.name, "Rust: Test $name", "cargo", rustTestArgs(crate, relative, document, line, name), hint)
      name != "main" -> return null
      relative == "src/main.rs" -> DetectedRunAction(file.name, "Rust: Run ${crate.name}", "cargo", listOf("run"), hint)
      relative.startsWith("src/bin/") -> {
        val binary = relative.removePrefix("src/bin/").removeSuffix("/main.rs").removeSuffix(".rs")
        DetectedRunAction(file.name, "Rust: Run $binary", "cargo", listOf("run", "--bin", binary), hint)
      }
      relative.startsWith("examples/") -> {
        val example = relative.removePrefix("examples/").removeSuffix("/main.rs").removeSuffix(".rs")
        DetectedRunAction(file.name, "Rust: Run example $example", "cargo", listOf("run", "--example", example), hint)
      }
      else -> return null
    }
    return RunTarget(crate.path, crate.name, action)
  }

  /**
   * The arguments that run exactly the test [name]: the Cargo target of the file, the module path and `--exact`, as RustRover does.
   * When the target of the file is not clear, the name alone is a filter, and tests whose names contain it run too.
   */
  private fun rustTestArgs(crate: VirtualFile, relative: String, document: Document, line: Int, name: String): List<String> {
    val cargo = CargoCrate(Path.of(crate.path))
    val (targetArgs, fileModules) = when {
      relative.startsWith("tests/") -> {
        val testName = relative.removePrefix("tests/").substringBefore('/').removeSuffix(".rs")
        listOf("--test", testName) to modulesOfFile(relative.removePrefix("tests/$testName").removePrefix("/").removePrefix(".rs"))
      }
      relative.startsWith("src/bin/") -> {
        val binary = relative.removePrefix("src/bin/").substringBefore('/').removeSuffix(".rs")
        listOf("--bin", binary) to modulesOfFile(relative.removePrefix("src/bin/$binary").removePrefix("/").removePrefix(".rs"))
      }
      relative.startsWith("src/") -> {
        val inMain = relative == "src/main.rs" || !cargo.hasLibrary
        val binary = cargo.mainBinary()
        val target = when {
          !inMain -> listOf("--lib")
          binary != null -> listOf("--bin", binary)
          else -> return listOf("test", name)
        }
        target to modulesOfFile(relative.removePrefix("src/"))
      }
      else -> return listOf("test", name)
    }
    val path = (fileModules + inlineModules(document, line) + name).joinToString("::")
    return listOf("test") + targetArgs + listOf(path, "--", "--exact")
  }

  /** The modules of a file below the root of its target: `a/b.rs` is `a::b`, `a/mod.rs` is `a`, and a root `lib.rs` or `main.rs` is the root. */
  private fun modulesOfFile(path: String): List<String> {
    val parts = path.removeSuffix(".rs").split('/').filter { it.isNotEmpty() }
    return when {
      parts.size == 1 && parts[0] in setOf("lib", "main") -> emptyList()
      parts.lastOrNull() == "mod" -> parts.dropLast(1)
      else -> parts
    }
  }

  /** The `mod name {` blocks around [line], from the outside in. Braces in strings and comments can mislead it. */
  private fun inlineModules(document: Document, line: Int): List<String> {
    val open = ArrayDeque<Pair<String, Int>>()
    var depth = 0
    for (index in 0 until line) {
      val text = lineText(document, index).substringBefore("//")
      var pending = RUST_INLINE_MOD.find(text)?.groupValues?.get(1)
      for (char in text) {
        if (char == '{') {
          pending?.let { open.addLast(it to depth) }
          pending = null
          depth++
        }
        else if (char == '}') {
          depth--
          while (open.isNotEmpty() && open.last().second >= depth) open.removeLast()
        }
      }
    }
    return open.map { it.first }
  }

  /** The attributes of a Rust function are on the lines above it. A blank line or code ends them. */
  private fun hasTestAttribute(document: Document, line: Int): Boolean {
    for (previous in (line - 1) downTo maxOf(0, line - MAX_ATTRIBUTE_LINES)) {
      val text = lineText(document, previous).trim()
      if (RUST_TEST_ATTRIBUTE.containsMatchIn(text)) return true
      if (!text.startsWith("#[") && !text.startsWith("//")) return false
    }
    return false
  }

  private fun findCargoDirectory(file: VirtualFile): VirtualFile? =
    generateSequence(file.parent) { it.parent }.firstOrNull { it.findChild("Cargo.toml") != null }

  private fun lineText(document: Document, line: Int): String =
    document.getText(TextRange(document.getLineStartOffset(line), document.getLineEndOffset(line)))
}

/** Shows a Run icon on each `main` function and test of a Go or Rust file. The icon starts a Cobalt run configuration. */
internal class CobaltRunLineMarkerContributor : RunLineMarkerContributor() {
  override fun getInfo(element: PsiElement): Info? {
    if (element.firstChild != null || element is PsiWhiteSpace || !isFirstOnLine(element)) return null
    CobaltGutterTargets.find(element) ?: return null
    return withExecutorActions(AllIcons.RunConfigurations.TestState.Run)
  }

  /** The platform asks for each leaf. Only the first leaf of a line gets the icon, so a line has one icon. */
  private fun isFirstOnLine(element: PsiElement): Boolean {
    val file = element.containingFile ?: return false
    val document = PsiDocumentManager.getInstance(file.project).getDocument(file) ?: return false
    val offset = element.textRange.startOffset
    if (offset > document.textLength) return false
    val lineStart = document.getLineStartOffset(document.getLineNumber(offset))
    return document.charsSequence.subSequence(lineStart, offset).isBlank()
  }
}
