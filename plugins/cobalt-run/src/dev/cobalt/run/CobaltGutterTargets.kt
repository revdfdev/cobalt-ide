package dev.cobalt.run

import com.intellij.execution.lineMarker.RunLineMarkerContributor
import com.intellij.icons.AllIcons
import com.intellij.openapi.editor.Document
import com.intellij.openapi.util.TextRange
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiWhiteSpace

private val GO_FUNC = Regex("""^func\s+(main|Test\w*|Benchmark\w*|Example\w*)\s*\(""")
private val GO_PACKAGE_MAIN = Regex("""^package\s+main\b""", RegexOption.MULTILINE)
private val RUST_FN = Regex("""^\s*(?:pub(?:\([^)]*\))?\s+)?(?:async\s+)?fn\s+(\w+)\s*[(<]""")
private val RUST_TEST_ATTRIBUTE = Regex("""^\s*#\[(?:\w+::)*test\b""")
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
      hasTestAttribute(document, line) -> DetectedRunAction(file.name, "Rust: Test $name", "cargo", listOf("test", name), hint)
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
