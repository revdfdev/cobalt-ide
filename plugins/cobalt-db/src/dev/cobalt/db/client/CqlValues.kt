package dev.cobalt.db.client

import java.math.BigDecimal
import java.math.BigInteger
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

/** [parameters] are the types of the elements, and [names] the names of the fields of a user-defined type. */
internal class CqlType(val code: Int, val parameters: List<CqlType> = emptyList(), val names: List<String> = emptyList())

/** An identifier with quotes only if CQL needs them. */
internal fun quoteCql(name: String): String = if (Regex("[a-z][a-z0-9_]*").matches(name)) name else "\"${name.replace("\"", "\"\"")}\""

/** The text of a value in the form of a CQL literal, but a text or a date at the top level has no quotes. */
internal fun cqlText(type: CqlType, bytes: ByteArray): String = runCatching { decode(type, ByteBuffer.wrap(bytes), isNested = false) }.getOrElse { hex(bytes) }

private fun decode(type: CqlType, bb: ByteBuffer, isNested: Boolean): String {
  fun quoted(text: String) = if (isNested) "'${text.replace("'", "''")}'" else text
  return when (type.code) {
    0x0001, 0x000A, 0x000D -> quoted(String(rest(bb), StandardCharsets.UTF_8)) // ascii, text, varchar
    0x0002, 0x0005 -> bb.long.toString() // bigint, counter
    0x0004 -> (bb.get().toInt() != 0).toString() // boolean
    0x0006 -> { // decimal
      val scale = bb.int
      BigDecimal(BigInteger(rest(bb)), scale).toString()
    }
    0x0007 -> bb.double.toString()
    0x0008 -> bb.float.toString()
    0x0009 -> bb.int.toString()
    0x000B -> quoted(Instant.ofEpochMilli(bb.long).toString()) // timestamp
    0x000C, 0x000F -> UUID(bb.long, bb.long).toString() // uuid, timeuuid
    0x000E -> BigInteger(rest(bb)).toString() // varint
    0x0010 -> quoted(InetAddress.getByAddress(rest(bb)).hostAddress) // inet
    0x0011 -> quoted(LocalDate.ofEpochDay((bb.int.toLong() and 0xFFFFFFFFL) - (1L shl 31)).toString()) // date
    0x0012 -> quoted(LocalTime.ofNanoOfDay(bb.long).toString()) // time
    0x0013 -> bb.short.toString() // smallint
    0x0014 -> bb.get().toString() // tinyint
    0x0015 -> "${vint(bb)}mo${vint(bb)}d${vint(bb)}ns" // duration
    0x0020 -> List(count(bb)) { element(type.parameters[0], bb) }.joinToString(", ", "[", "]")
    0x0022 -> List(count(bb)) { element(type.parameters[0], bb) }.joinToString(", ", "{", "}")
    0x0021 -> List(count(bb)) { "${element(type.parameters[0], bb)}: ${element(type.parameters[1], bb)}" }.joinToString(", ", "{", "}")
    // The server leaves out the fields that a later ALTER TYPE added.
    0x0030 -> type.parameters.mapIndexed { i, field -> "${quoteCql(type.names[i])}: ${if (bb.hasRemaining()) element(field, bb) else "null"}" }.joinToString(", ", "{", "}")
    0x0031 -> type.parameters.map { if (bb.hasRemaining()) element(it, bb) else "null" }.joinToString(", ", "(", ")")
    else -> hex(rest(bb))
  }
}

/** The server sends the number of elements. Each one has at least a length of 4 bytes. */
private fun count(bb: ByteBuffer): Int = bb.int.also { require(it in 0..bb.remaining() / 4) }

private fun element(type: CqlType, bb: ByteBuffer): String {
  val length = bb.int
  if (length < 0) return "null"
  val part = bb.slice(bb.position(), length)
  bb.position(bb.position() + length)
  return decode(type, part, isNested = true)
}

/** A signed number of 1 to 9 bytes. The leading one bits of the first byte count the bytes after it. */
private fun vint(bb: ByteBuffer): Long {
  val first = bb.get().toInt() and 0xFF
  val extra = Integer.numberOfLeadingZeros(first.inv() and 0xFF) - 24
  var value = if (extra >= 7) 0L else (first and (0xFF shr (extra + 1))).toLong()
  repeat(extra) { value = (value shl 8) or (bb.get().toLong() and 0xFF) }
  return (value ushr 1) xor -(value and 1)
}

private fun rest(bb: ByteBuffer): ByteArray = ByteArray(bb.remaining()).also(bb::get)

private fun hex(bytes: ByteArray): String = "0x" + bytes.joinToString("") { "%02x".format(it) }
