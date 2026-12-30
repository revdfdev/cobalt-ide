package dev.cobalt.db.client

import java.io.ByteArrayOutputStream
import java.math.BigDecimal
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.Base64
import java.util.HexFormat

/**
 * Reads and writes BSON documents. A type that JSON does not have is a map in the canonical form of Extended JSON,
 * for example `{ "$oid": "..." }`, so a document keeps its types from the server to the editor and back.
 */
internal object Bson {
  const val OBJECT_ID = "\$oid"
  const val DATE = "\$date"
  const val LONG = "\$numberLong"
  const val INT = "\$numberInt"
  const val DOUBLE = "\$numberDouble"
  const val DECIMAL = "\$numberDecimal"
  const val BINARY = "\$binary"
  const val REGEX = "\$regularExpression"
  const val TIMESTAMP = "\$timestamp"
  const val MIN_KEY = "\$minKey"
  const val MAX_KEY = "\$maxKey"
  const val UNDEFINED = "\$undefined"
  const val SYMBOL = "\$symbol"
  const val CODE = "\$code"
  const val SCOPE = "\$scope"
  const val DB_POINTER = "\$dbPointer"

  private val OBJECT_ID_PATTERN = Regex("[0-9a-fA-F]{24}")
  private const val DECIMAL_BIAS = 6176
  private const val DECIMAL_MAX_DIGITS = 34
  private val DECIMAL_NAN = 0x7C00000000000000L
  private val DECIMAL_INFINITY = 0x7800000000000000L

  fun binary(value: ByteArray, subType: Int = 0): Map<String, Any?> =
    mapOf(BINARY to mapOf("base64" to Base64.getEncoder().encodeToString(value), "subType" to "%02x".format(subType)))

  fun binaryBytes(value: Any?): ByteArray? {
    val body = (value as? Map<*, *>)?.get(BINARY) as? Map<*, *> ?: return null
    return Base64.getDecoder().decode(body["base64"].toString())
  }

  fun encode(document: Map<*, *>): ByteArray {
    val body = ByteArrayOutputStream()
    for ((key, value) in document) writeElement(body, key.toString(), value)
    body.write(0)
    val out = ByteArrayOutputStream(4 + body.size())
    out.write(le32(4 + body.size()))
    body.writeTo(out)
    return out.toByteArray()
  }

  private fun writeElement(out: ByteArrayOutputStream, key: String, value: Any?) {
    fun header(type: Int) {
      out.write(type)
      writeCString(out, key)
    }
    when (value) {
      null -> header(0x0A)
      is Boolean -> {
        header(0x08)
        out.write(if (value) 1 else 0)
      }
      is Int -> {
        header(0x10)
        out.write(le32(value))
      }
      is Long -> {
        header(0x12)
        out.write(le64(value))
      }
      is Double -> {
        header(0x01)
        out.write(le64(value.toRawBits()))
      }
      is ByteArray -> writeElement(out, key, binary(value))
      is Map<*, *> -> if (!writeSpecial(out, ::header, value)) {
        header(0x03)
        out.write(encode(value))
      }
      is List<*> -> {
        header(0x04)
        out.write(encode(value.withIndex().associate { (index, item) -> index.toString() to item }))
      }
      else -> {
        header(0x02)
        writeString(out, value.toString())
      }
    }
  }

  /** Returns `false` if [value] is a usual document. */
  private fun writeSpecial(out: ByteArrayOutputStream, header: (Int) -> Unit, value: Map<*, *>): Boolean {
    val name = value.keys.firstOrNull() as? String ?: return false
    if (!name.startsWith('$')) return false
    val content = value[name]
    if (value.size == 2 && name == CODE && value[SCOPE] is Map<*, *>) {
      val code = ByteArrayOutputStream().also { writeString(it, content.toString()) }.toByteArray()
      val scope = encode(value[SCOPE] as Map<*, *>)
      header(0x0F)
      out.write(le32(4 + code.size + scope.size))
      out.write(code)
      out.write(scope)
      return true
    }
    if (value.size != 1) return false
    when (name) {
      OBJECT_ID -> {
        require(content is String && OBJECT_ID_PATTERN.matches(content)) { "An ObjectId needs 24 hexadecimal digits" }
        header(0x07)
        out.write(HexFormat.of().parseHex(content))
      }
      DATE -> {
        header(0x09)
        out.write(le64(dateMillis(content)))
      }
      LONG -> {
        header(0x12)
        out.write(le64(content.toString().toLong()))
      }
      INT -> {
        header(0x10)
        out.write(le32(content.toString().toInt()))
      }
      DOUBLE -> {
        header(0x01)
        out.write(le64(content.toString().toDouble().toRawBits()))
      }
      DECIMAL -> {
        header(0x13)
        out.write(encodeDecimal(content.toString()))
      }
      BINARY -> {
        val body = content as? Map<*, *> ?: return false
        val bytes = Base64.getDecoder().decode(body["base64"].toString())
        header(0x05)
        out.write(le32(bytes.size))
        out.write(body["subType"].toString().toInt(16))
        out.write(bytes)
      }
      REGEX -> {
        val body = content as? Map<*, *> ?: return false
        header(0x0B)
        writeCString(out, body["pattern"].toString())
        writeCString(out, body["options"]?.toString().orEmpty())
      }
      TIMESTAMP -> {
        val body = content as? Map<*, *> ?: return false
        header(0x11)
        out.write(le32(body["i"].toString().toUInt().toInt()))
        out.write(le32(body["t"].toString().toUInt().toInt()))
      }
      MIN_KEY -> header(0xFF)
      MAX_KEY -> header(0x7F)
      UNDEFINED -> header(0x06)
      SYMBOL -> {
        header(0x0E)
        writeString(out, content.toString())
      }
      CODE -> {
        header(0x0D)
        writeString(out, content.toString())
      }
      DB_POINTER -> {
        val body = content as? Map<*, *> ?: return false
        header(0x0C)
        writeString(out, body["\$ref"].toString())
        out.write(HexFormat.of().parseHex((body["\$id"] as Map<*, *>)[OBJECT_ID].toString()))
      }
      else -> return false
    }
    return true
  }

  fun decode(bytes: ByteArray, start: Int): Map<String, Any?> = Reader(bytes, start).document()

  private class Reader(bytes: ByteArray, start: Int) {
    private val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).position(start)

    fun document(): Map<String, Any?> {
      val end = buffer.position() + buffer.int
      val result = LinkedHashMap<String, Any?>()
      while (true) {
        val type = buffer.get().toInt() and 0xFF
        if (type == 0) break
        val key = cString()
        result[key] = value(type, key)
      }
      check(buffer.position() == end) { "Invalid BSON document length" }
      return result
    }

    private fun value(type: Int, key: String): Any? = when (type) {
      0x01 -> buffer.double
      0x02 -> string()
      0x03 -> document()
      0x04 -> document().values.toList()
      0x05 -> {
        val length = buffer.int
        val subType = buffer.get().toInt() and 0xFF
        binary(bytes(length), subType)
      }
      0x06 -> mapOf(UNDEFINED to true)
      0x07 -> objectId()
      0x08 -> buffer.get() != 0.toByte()
      0x09 -> mapOf(DATE to dateText(buffer.long))
      0x0A -> null
      0x0B -> mapOf(REGEX to linkedMapOf("pattern" to cString(), "options" to cString()))
      0x0C -> mapOf(DB_POINTER to linkedMapOf("\$ref" to string(), "\$id" to objectId()))
      0x0D -> mapOf(CODE to string())
      0x0E -> mapOf(SYMBOL to string())
      0x0F -> {
        buffer.int
        linkedMapOf(CODE to string(), SCOPE to document())
      }
      0x10 -> buffer.int
      0x11 -> {
        val increment = unsignedInt()
        mapOf(TIMESTAMP to linkedMapOf("t" to unsignedInt(), "i" to increment))
      }
      0x12 -> buffer.long
      0x13 -> {
        val low = buffer.long
        mapOf(DECIMAL to decodeDecimal(buffer.long, low))
      }
      0x7F -> mapOf(MAX_KEY to 1)
      0xFF -> mapOf(MIN_KEY to 1)
      else -> error("Unsupported BSON type 0x${type.toString(16)} for field '$key'")
    }

    /** An `Int` if the value fits, as the parser of the editor text does. */
    private fun unsignedInt(): Number = buffer.int.let { if (it >= 0) it else it.toUInt().toLong() }

    private fun objectId() = mapOf(OBJECT_ID to HexFormat.of().formatHex(bytes(12)))

    private fun bytes(length: Int): ByteArray {
      require(length in 0..buffer.remaining()) { "Invalid BSON length" }
      return ByteArray(length).also(buffer::get)
    }

    private fun string(): String = String(bytes(buffer.int), StandardCharsets.UTF_8).dropLast(1)

    private fun cString(): String {
      val start = buffer.position()
      while (buffer.get() != 0.toByte()) Unit
      return String(buffer.array(), start, buffer.position() - start - 1, StandardCharsets.UTF_8)
    }
  }

  /** A date outside the years 0 to 9999 has no ISO form in Extended JSON, so it stays a number. */
  private fun dateText(millis: Long): Any {
    val text = Instant.ofEpochMilli(millis).toString()
    return if (text[0].isDigit()) text else millis
  }

  private fun dateMillis(content: Any?): Long = when (content) {
    is Number -> content.toLong()
    else -> parseDate(content.toString())
  }

  private fun decodeDecimal(high: Long, low: Long): String {
    val sign = if (high < 0) "-" else ""
    if (high and DECIMAL_NAN == DECIMAL_NAN) return "NaN"
    if (high and DECIMAL_INFINITY == DECIMAL_INFINITY) return "${sign}Infinity"
    // With this bit pattern, the coefficient is always too large, and the standard says that its value is zero.
    if (high ushr 61 and 3 == 3L) return "${sign}0"
    val exponent = (high ushr 49 and 0x3FFF).toInt() - DECIMAL_BIAS
    val coefficient = BigInteger.valueOf(high and 0x1FFFFFFFFFFFFL).shiftLeft(64).or(BigInteger(java.lang.Long.toUnsignedString(low)))
    return sign + BigDecimal(coefficient, -exponent)
  }

  private fun encodeDecimal(text: String): ByteArray {
    val (high, low) = when (text) {
      "NaN" -> DECIMAL_NAN to 0L
      "Infinity" -> DECIMAL_INFINITY to 0L
      "-Infinity" -> (DECIMAL_INFINITY or Long.MIN_VALUE) to 0L
      else -> {
        val number = BigDecimal(text)
        require(number.precision() <= DECIMAL_MAX_DIGITS) { "A Decimal128 has at most $DECIMAL_MAX_DIGITS digits" }
        val exponent = DECIMAL_BIAS - number.scale()
        require(exponent in 0..2 * DECIMAL_BIAS - 1 + DECIMAL_MAX_DIGITS) { "The exponent of the Decimal128 is out of range" }
        val coefficient = number.unscaledValue().abs()
        val sign = if (text.startsWith('-')) Long.MIN_VALUE else 0L
        (sign or (exponent.toLong() shl 49) or coefficient.shiftRight(64).toLong()) to coefficient.toLong()
      }
    }
    return ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putLong(low).putLong(high).array()
  }

  private fun writeString(out: ByteArrayOutputStream, value: String) {
    val bytes = value.toByteArray(StandardCharsets.UTF_8)
    out.write(le32(bytes.size + 1))
    out.write(bytes)
    out.write(0)
  }

  private fun writeCString(out: ByteArrayOutputStream, value: String) {
    require('\u0000' !in value) { "A field name cannot contain a null character" }
    out.write(value.toByteArray(StandardCharsets.UTF_8))
    out.write(0)
  }

  private fun le32(value: Int): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()
  private fun le64(value: Long): ByteArray = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(value).array()
}
