package dev.cobalt.db.ui

import dev.cobalt.db.model.DbQueryResult
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

internal object ResultExporter {
  fun toCsv(result: DbQueryResult): String = buildString {
    appendLine(result.columns.joinToString(",") { escapeCsv(it) })
    for (row in result.rows) {
      appendLine(row.joinToString(",") { escapeCsv(it) })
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
          if (value == "NULL") {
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
        else -> append(ch)
      }
    }
  }
}
