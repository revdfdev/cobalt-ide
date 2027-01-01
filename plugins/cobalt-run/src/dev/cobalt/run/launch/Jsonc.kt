package dev.cobalt.run.launch

import dev.cobalt.run.CobaltRunBundle

/** A syntax error in a JSON with comments file. [line] and [column] start at 1. */
internal class JsoncException(message: String, val line: Int, val column: Int) : Exception(message)

/**
 * Reads JSON with comments, the format of `.vscode/launch.json`. It accepts `//` and `/* */` comments and trailing commas.
 * An object becomes a [Map] in file order, an array a [List], a number a [Double], and `null` stays `null`.
 */
internal object Jsonc {
  private const val MAX_DEPTH = 64

  fun parse(text: String): Any? {
    val reader = Reader(text)
    val value = reader.value(0)
    reader.skipBlank()
    if (!reader.atEnd()) reader.fail(CobaltRunBundle.message("jsonc.trailing.text"))
    return value
  }

  private class Reader(private val text: String) {
    private var position = 0

    fun atEnd(): Boolean = position >= text.length

    fun value(depth: Int): Any? {
      if (depth > MAX_DEPTH) fail(CobaltRunBundle.message("jsonc.too.deep"))
      skipBlank()
      if (atEnd()) fail(CobaltRunBundle.message("jsonc.unexpected.end"))
      return when (val char = text[position]) {
        '{' -> objectValue(depth)
        '[' -> arrayValue(depth)
        '"' -> stringValue()
        't' -> word("true", true)
        'f' -> word("false", false)
        'n' -> word("null", null)
        else -> if (char == '-' || char.isDigit()) numberValue() else fail(CobaltRunBundle.message("jsonc.unexpected.character", char))
      }
    }

    private fun objectValue(depth: Int): Map<String, Any?> {
      position++
      val result = LinkedHashMap<String, Any?>()
      while (true) {
        skipBlank()
        if (atEnd()) fail(CobaltRunBundle.message("jsonc.object.not.closed"))
        if (text[position] == '}') {
          position++
          return result
        }
        if (text[position] != '"') fail(CobaltRunBundle.message("jsonc.expected.name"))
        val key = stringValue()
        skipBlank()
        if (atEnd() || text[position] != ':') fail(CobaltRunBundle.message("jsonc.expected.colon"))
        position++
        result[key] = value(depth + 1)
        skipBlank()
        if (!atEnd() && text[position] == ',') {
          position++
        }
        else if (atEnd() || text[position] != '}') {
          fail(CobaltRunBundle.message("jsonc.expected.object.separator"))
        }
      }
    }

    private fun arrayValue(depth: Int): List<Any?> {
      position++
      val result = mutableListOf<Any?>()
      while (true) {
        skipBlank()
        if (atEnd()) fail(CobaltRunBundle.message("jsonc.array.not.closed"))
        if (text[position] == ']') {
          position++
          return result
        }
        result += value(depth + 1)
        skipBlank()
        if (!atEnd() && text[position] == ',') {
          position++
        }
        else if (atEnd() || text[position] != ']') {
          fail(CobaltRunBundle.message("jsonc.expected.array.separator"))
        }
      }
    }

    private fun stringValue(): String {
      val start = position
      position++
      val result = StringBuilder()
      while (true) {
        if (atEnd() || text[position] == '\n') {
          position = start
          fail(CobaltRunBundle.message("jsonc.string.not.closed"))
        }
        val char = text[position++]
        when (char) {
          '"' -> return result.toString()
          '\\' -> {
            if (atEnd()) fail(CobaltRunBundle.message("jsonc.string.not.closed"))
            when (val escaped = text[position++]) {
              '"', '\\', '/' -> result.append(escaped)
              'b' -> result.append('\b')
              'f' -> result.append('\u000C')
              'n' -> result.append('\n')
              'r' -> result.append('\r')
              't' -> result.append('\t')
              'u' -> {
                val hex = text.substring(position, minOf(position + 4, text.length))
                val code = hex.takeIf { it.length == 4 }?.toIntOrNull(16) ?: fail(CobaltRunBundle.message("jsonc.bad.unicode"))
                result.append(code.toChar())
                position += 4
              }
              else -> fail(CobaltRunBundle.message("jsonc.unknown.escape", escaped))
            }
          }
          else -> result.append(char)
        }
      }
    }

    private fun numberValue(): Double {
      val start = position
      while (!atEnd() && (text[position].isDigit() || text[position] in "+-.eE")) position++
      return text.substring(start, position).toDoubleOrNull() ?: run {
        position = start
        fail(CobaltRunBundle.message("jsonc.bad.number"))
      }
    }

    private fun <T> word(word: String, value: T): T {
      if (!text.startsWith(word, position)) fail(CobaltRunBundle.message("jsonc.unexpected.word"))
      position += word.length
      return value
    }

    /** Skips white space and comments. */
    fun skipBlank() {
      while (!atEnd()) {
        val char = text[position]
        when {
          char.isWhitespace() || char == '\uFEFF' -> position++
          text.startsWith("//", position) -> {
            while (!atEnd() && text[position] != '\n') position++
          }
          text.startsWith("/*", position) -> {
            val end = text.indexOf("*/", position + 2)
            if (end < 0) fail(CobaltRunBundle.message("jsonc.comment.not.closed"))
            position = end + 2
          }
          else -> return
        }
      }
    }

    fun fail(message: String): Nothing {
      val before = text.substring(0, minOf(position, text.length))
      val line = before.count { it == '\n' } + 1
      val column = position - (before.lastIndexOf('\n') + 1) + 1
      throw JsoncException(message, line, column)
    }
  }
}
