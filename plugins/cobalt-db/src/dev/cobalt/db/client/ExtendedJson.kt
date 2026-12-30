package dev.cobalt.db.client

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeParseException
import java.util.Base64
import java.util.HexFormat

/** Writes values as Extended JSON. [parse] also reads the forms of the Mongo shell, for example `{ _id: ObjectId('...') }`. */
internal object ExtendedJson {
  fun parse(text: String): Any? = Parser(text).parseAll()

  fun parseDocument(text: String): Map<String, Any?> {
    if (text.isBlank()) return emptyMap()
    @Suppress("UNCHECKED_CAST")
    return parse(text) as? Map<String, Any?> ?: error("Enter a document, for example { status: 'active' }")
  }

  /** One line. An Int64 looks like a usual number, because the reader only looks at it. */
  fun compact(value: Any?): String = StringBuilder().also { write(it, value, indent = null, exactTypes = false) }.toString()

  /** More lines, with all types, so that an editor can send the text back without a change of a type. */
  fun pretty(value: Any?): String = StringBuilder().also { write(it, value, indent = 0, exactTypes = true) }.toString()

  private fun write(out: StringBuilder, value: Any?, indent: Int?, exactTypes: Boolean) {
    when (value) {
      null, is Boolean, is Int -> out.append(value)
      is Long -> if (exactTypes) out.append("{ \"${Bson.LONG}\": \"$value\" }") else out.append(value)
      is Double -> if (value.isFinite()) out.append(value) else out.append("{ \"${Bson.DOUBLE}\": \"$value\" }")
      is Number -> out.append(value)
      is List<*> -> writeItems(out, '[', ']', value, indent) { item, next -> write(out, item, next, exactTypes) }
      is Map<*, *> -> {
        val isSpecial = (value.keys.firstOrNull() as? String)?.startsWith('$') == true && value.size == 1
        val exactItems = exactTypes && Bson.TIMESTAMP !in value
        writeItems(out, '{', '}', value.entries, if (isSpecial) null else indent) { (key, item), next ->
          quote(out, key.toString())
          out.append(": ")
          write(out, item, next, exactItems)
        }
      }
      else -> quote(out, value.toString())
    }
  }

  private fun <T> writeItems(out: StringBuilder, open: Char, close: Char, items: Collection<T>, indent: Int?, writeItem: (T, Int?) -> Unit) {
    if (items.isEmpty()) {
      out.append(open).append(close)
      return
    }
    val next = indent?.plus(1)
    fun separate(level: Int?) {
      if (level == null) out.append(' ') else out.append('\n').append("  ".repeat(level))
    }
    out.append(open)
    items.forEachIndexed { index, item ->
      if (index > 0) out.append(',')
      separate(next)
      writeItem(item, next)
    }
    separate(indent)
    out.append(close)
  }

  private fun quote(out: StringBuilder, text: String) {
    out.append('"')
    for (char in text) {
      when (char) {
        '\\' -> out.append("\\\\")
        '"' -> out.append("\\\"")
        '\n' -> out.append("\\n")
        '\r' -> out.append("\\r")
        '\t' -> out.append("\\t")
        else -> if (char < ' ') out.append("\\u%04x".format(char.code)) else out.append(char)
      }
    }
    out.append('"')
  }

  private class Parser(private val text: String) {
    private var position = 0

    fun parseAll(): Any? {
      val value = value()
      skipSpace()
      if (peek() == ';') position++
      skipSpace()
      if (position < text.length) fail("Unexpected text")
      return value
    }

    private fun value(): Any? {
      skipSpace()
      val char = peek() ?: fail("Unexpected end of the text")
      return when {
        char == '{' -> document()
        char == '[' -> array()
        char == '"' || char == '\'' -> string()
        char == '/' -> regex()
        char == '-' || char == '+' || char == '.' || char.isDigit() -> number()
        isNameChar(char) -> named()
        else -> fail("Unexpected character '$char'")
      }
    }

    /** A number type becomes a Kotlin number, as in [Bson.decode], so that equal values are equal objects. */
    private fun document(): Any {
      val result = LinkedHashMap<String, Any?>()
      items('}') {
        val key = if (peek() == '"' || peek() == '\'') string() else name()
        skipSpace()
        if (peek() != ':') fail("Expected ':' after \"$key\"")
        position++
        result[key] = value()
      }
      val content = result.values.singleOrNull() as? String ?: return result
      return when (result.keys.single()) {
        Bson.LONG -> content.toLong()
        Bson.INT -> content.toInt()
        Bson.DOUBLE -> content.toDouble()
        else -> result
      }
    }

    private fun array(): List<Any?> = buildList<Any?> { items(']') { add(value()) } }

    /** Reads the items after the opening character. A comma after the last item is allowed. */
    private fun items(close: Char, readItem: () -> Unit) {
      position++
      while (true) {
        skipSpace()
        if (peek() == close) break
        readItem()
        skipSpace()
        when (peek()) {
          ',' -> position++
          close -> break
          else -> fail("Expected ',' or '$close'")
        }
      }
      position++
    }

    private fun named(): Any? {
      val name = name()
      when (name) {
        "true" -> return true
        "false" -> return false
        "null" -> return null
        "undefined" -> return mapOf(Bson.UNDEFINED to true)
        "NaN", "Infinity" -> return name.toDouble()
        "new" -> {
          skipSpace()
          return named()
        }
      }
      skipSpace()
      val arguments = if (peek() == '(') buildList<Any?> { items(')') { add(value()) } } else null
      val first = arguments?.firstOrNull()
      return when (name) {
        "MinKey" -> mapOf(Bson.MIN_KEY to 1)
        "MaxKey" -> mapOf(Bson.MAX_KEY to 1)
        else -> {
          if (arguments == null) fail("Unknown word \"$name\". Put a text value in quotes")
          when (name) {
            "ObjectId" -> mapOf(Bson.OBJECT_ID to (first ?: fail("ObjectId needs a value")))
            "ISODate", "Date" -> mapOf(Bson.DATE to if (first == null) Instant.now().toString() else if (first is Number) first else Instant.ofEpochMilli(parseDate(first.toString())).toString())
            "NumberLong", "Long" -> first.toString().toLong()
            "NumberInt", "Int32" -> first.toString().toInt()
            "Double" -> first.toString().toDouble()
            "NumberDecimal", "Decimal128" -> mapOf(Bson.DECIMAL to first.toString())
            "UUID" -> Bson.binary(HexFormat.of().parseHex(first.toString().replace("-", "")), subType = 4)
            "BinData" -> Bson.binary(Base64.getDecoder().decode(arguments.getOrNull(1).toString()), first as? Int ?: 0)
            "Timestamp" -> mapOf(Bson.TIMESTAMP to (first as? Map<*, *> ?: linkedMapOf("t" to first, "i" to arguments.getOrNull(1))))
            "RegExp" -> mapOf(Bson.REGEX to linkedMapOf("pattern" to first.toString(), "options" to arguments.getOrNull(1)?.toString().orEmpty()))
            else -> fail("Unknown function \"$name\"")
          }
        }
      }
    }

    private fun name(): String {
      val start = position
      while (peek()?.let(::isNameChar) == true) position++
      if (position == start) fail("Expected a field name")
      return text.substring(start, position)
    }

    private fun isNameChar(char: Char): Boolean = char.isLetterOrDigit() || char == '_' || char == '$'

    private fun regex(): Map<String, Any?> {
      val start = ++position
      var inClass = false
      while (true) {
        when (peek() ?: fail("The regular expression has no end")) {
          '\\' -> position++
          '[' -> inClass = true
          ']' -> inClass = false
          '/' -> if (!inClass) break
        }
        position++
      }
      val pattern = text.substring(start, position++)
      val optionsStart = position
      while (peek()?.isLetter() == true) position++
      return mapOf(Bson.REGEX to linkedMapOf("pattern" to pattern, "options" to text.substring(optionsStart, position)))
    }

    private fun string(): String {
      val quote = text[position++]
      val result = StringBuilder()
      while (true) {
        val char = peek() ?: fail("The text has no end quote")
        position++
        if (char == quote) return result.toString()
        if (char != '\\') {
          result.append(char)
          continue
        }
        when (val escaped = peek() ?: fail("The text has no end quote")) {
          'n' -> result.append('\n')
          'r' -> result.append('\r')
          't' -> result.append('\t')
          'b' -> result.append('\b')
          'f' -> result.append('\u000C')
          'u' -> {
            val code = text.substring(position + 1, minOf(position + 5, text.length)).takeIf { it.length == 4 }?.toIntOrNull(16)
            result.append((code ?: fail("Invalid \\u code")).toChar())
            position += 4
          }
          else -> result.append(escaped)
        }
        position++
      }
    }

    private fun number(): Any {
      val match = NUMBER.matchAt(text, position)
      if (match == null) {
        val sign = text[position++]
        if (sign == '-' && text.startsWith("Infinity", position)) {
          position += "Infinity".length
          return Double.NEGATIVE_INFINITY
        }
        fail("Invalid number")
      }
      position = match.range.last + 1
      val number = match.value
      val whole = if (number.any { it == '.' || it == 'e' || it == 'E' }) null else number.toLongOrNull()
      return when {
        whole == null -> number.toDouble()
        whole in Int.MIN_VALUE..Int.MAX_VALUE -> whole.toInt()
        else -> whole
      }
    }

    private fun skipSpace() {
      while (true) {
        when {
          peek()?.isWhitespace() == true -> position++
          text.startsWith("//", position) -> while (peek() != null && peek() != '\n') position++
          text.startsWith("/*", position) -> position = text.indexOf("*/", position + 2).let { if (it < 0) text.length else it + 2 }
          else -> return
        }
      }
    }

    private fun peek(): Char? = text.getOrNull(position)

    private fun fail(message: String): Nothing {
      val line = text.substring(0, minOf(position, text.length)).count { it == '\n' } + 1
      error("$message (line $line)")
    }
  }

  private val NUMBER = Regex("""[-+]?(\d+(\.\d*)?|\.\d+)([eE][-+]?\d+)?""")
}

/** As in the Mongo shell, a text without a time zone is UTC. */
internal fun parseDate(text: String): Long {
  val formats: List<(String) -> Instant> = listOf(
    { OffsetDateTime.parse(it).toInstant() },
    { LocalDateTime.parse(it).toInstant(ZoneOffset.UTC) },
    { LocalDate.parse(it).atStartOfDay(ZoneOffset.UTC).toInstant() },
  )
  for (format in formats) {
    try {
      return format(text).toEpochMilli()
    }
    catch (_: DateTimeParseException) {
      continue
    }
  }
  error("Invalid date \"$text\"")
}
