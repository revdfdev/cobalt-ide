package dev.cobalt.db.ui

import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.intellij.openapi.project.Project
import dev.cobalt.db.CobaltDbBundle
import dev.cobalt.db.model.DbQueryResult
import dev.cobalt.db.model.SQL_NULL
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.nio.file.Files
import javax.swing.JComponent

internal object ResultExporter {
  fun toCsv(result: DbQueryResult): String = buildString {
    appendLine(result.columns.joinToString(",") { escapeCsv(it) })
    for (row in result.rows) {
      appendLine(row.joinToString(",") { escapeCsv(it ?: SQL_NULL) })
    }
  }

  fun toJson(result: DbQueryResult): String {
    if (result.rawText != null && result.rawText.trimStart().let { it.startsWith('{') || it.startsWith('[') }) {
      return result.rawText
    }
    return buildString {
      append("[\n")
      result.rows.forEachIndexed { rIdx, row ->
        append("  { ")
        result.columns.forEachIndexed { cIdx, col ->
          if (cIdx > 0) append(", ")
          append('"').append(escapeJson(col)).append("\": ")
          val value = row.getOrElse(cIdx) { "" }
          if (value == null) {
            append("null")
          } else {
            append('"').append(escapeJson(value)).append('"')
          }
        }
        append(" }")
        if (rIdx < result.rows.lastIndex) append(",")
        append("\n")
      }
      append("]\n")
    }
  }

  /** Asks for a file and writes [result] as CSV or JSON, as the extension of the file says. */
  fun saveToFile(project: Project, component: JComponent, result: DbQueryResult, showStatus: (String) -> Unit) {
    val descriptor = FileSaverDescriptor(CobaltDbBundle.message("db.query.export"), CobaltDbBundle.message("db.query.export.description"), "json", "csv")
    val path = FileChooserFactory.getInstance().createSaveFileDialog(descriptor, project).save("results.json")?.file?.toPath() ?: return
    val content = if (path.fileName.toString().endsWith(".csv", ignoreCase = true)) toCsv(result) else toJson(result)
    runInBackground(component, { showStatus(CobaltDbBundle.message("db.toolwindow.status.error", it)) }, { Files.writeString(path, content) }) {
      showStatus(CobaltDbBundle.message("db.query.exported", path.fileName.toString()))
    }
  }

  fun copyToClipboard(text: String) {
    val selection = StringSelection(text)
    Toolkit.getDefaultToolkit().systemClipboard.setContents(selection, selection)
  }

  private fun escapeCsv(value: String): String {
    val needsQuotes = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
    if (!needsQuotes) return value
    return "\"${value.replace("\"", "\"\"")}\""
  }

  private fun escapeJson(value: String): String = buildString(value.length) {
    for (ch in value) {
      when (ch) {
        '\\' -> append("\\\\")
        '"' -> append("\\\"")
        '\n' -> append("\\n")
        '\r' -> append("\\r")
        '\t' -> append("\\t")
        else -> if (ch < ' ') append("\\u%04x".format(ch.code)) else append(ch)
      }
    }
  }
}
