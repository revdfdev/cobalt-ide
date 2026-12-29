package dev.cobalt.db.client

import dev.cobalt.db.model.CONNECT_TIMEOUT_MS
import dev.cobalt.db.model.DbClient
import dev.cobalt.db.model.DbConnectionConfig
import dev.cobalt.db.model.DbQueryResult
import dev.cobalt.db.model.MAX_RESULT_ROWS
import dev.cobalt.db.model.MongoAuthMechanism
import dev.cobalt.db.model.READ_TIMEOUT_MS
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.HexFormat
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pure-Kotlin MongoDB OP_MSG wire protocol client with minimal BSON encoder/decoder
 * and SCRAM-SHA-256 authentication.
 */
class MongoWireClient : DbClient {
  private val requestId = AtomicInteger(1)

  override fun listItems(config: DbConnectionConfig, password: String): List<String> {
    val db = config.database.ifBlank { "admin" }
    return open(config, password) { io ->
      val reply = io.command(db, linkedMapOf("listCollections" to 1))
      val cursor = reply["cursor"] as? Map<*, *> ?: return@open emptyList()
      val batch = cursor["firstBatch"] as? List<*> ?: return@open emptyList()
      batch.mapNotNull { (it as? Map<*, *>)?.get("name")?.toString() }
    }
  }

  override fun defaultQueryForItem(config: DbConnectionConfig, item: String): String {
    val escaped = item.replace("\\", "\\\\").replace("\"", "\\\"")
    return """{ "find": "$escaped", "filter": {} }"""
  }

  override fun execute(config: DbConnectionConfig, password: String, query: String): DbQueryResult {
    val start = System.nanoTime()
    val db = config.database.ifBlank { "admin" }
    val cmd = parseJsonObject(query.trim())
    val reply = open(config, password) { io -> io.command(db, cmd) }
    val elapsed = (System.nanoTime() - start) / 1_000_000
    val ok = (reply["ok"] as? Number)?.toDouble() ?: 0.0
    if (ok == 0.0) {
      error(reply["errmsg"]?.toString() ?: "MongoDB command failed")
    }
    val raw = toJson(reply, 0)
    val docs = extractDocs(reply)
    return if (docs.isEmpty()) {
      DbQueryResult(listOf("result"), listOf(listOf(raw.lineSequence().firstOrNull() ?: "{}")), elapsedMs = elapsed, rawText = raw)
    } else {
      val columns = LinkedHashSet<String>()
      docs.take(MAX_RESULT_ROWS).forEach { columns.addAll(it.keys) }
      val colList = columns.toList()
      val rows = docs.take(MAX_RESULT_ROWS).map { doc -> colList.map { key -> doc[key]?.let { toJson(it, 0) } ?: "null" } }
      DbQueryResult(colList, rows, elapsedMs = elapsed, rawText = raw)
    }
  }

  private fun extractDocs(reply: Map<String, Any?>): List<Map<String, Any?>> {
    val cursor = reply["cursor"] as? Map<*, *> ?: return listOf(reply)
    val batch = cursor["firstBatch"] as? List<*> ?: return listOf(reply)
    return batch.mapNotNull { doc ->
      @Suppress("UNCHECKED_CAST")
      doc as? Map<String, Any?>
    }
  }

  private fun <T> open(config: DbConnectionConfig, password: String, block: (OpMsgIo) -> T): T {
    val rawSocket = Socket()
    rawSocket.connect(InetSocketAddress(config.host, config.port), CONNECT_TIMEOUT_MS)
    rawSocket.soTimeout = READ_TIMEOUT_MS
    val socket = try {
      if (config.useTls) {
        rawSocket.startTls(config.host, config.port)
      } else {
        rawSocket
      }
    } catch (ex: Throwable) {
      runCatching { rawSocket.close() }
      throw ex
    }

    socket.use { s ->
      val io = OpMsgIo(BufferedInputStream(s.getInputStream()), BufferedOutputStream(s.getOutputStream()), requestId)
      if (config.authMechanism != MongoAuthMechanism.NONE && config.username.isNotBlank() && password.isNotEmpty()) {
        val authDb = config.authSource.ifBlank { "admin" }
        when (config.authMechanism) {
          MongoAuthMechanism.SCRAM_SHA_256 -> authenticateScram(io, authDb, config.username, password, sha256Mode = true)
          MongoAuthMechanism.SCRAM_SHA_1 -> authenticateScram(io, authDb, config.username, password, sha256Mode = false)
          MongoAuthMechanism.DEFAULT -> {
            try {
              authenticateScram(io, authDb, config.username, password, sha256Mode = true)
            } catch (ex: IllegalStateException) {
              val msg = ex.message.orEmpty()
              if (msg.contains("mechanism", ignoreCase = true) || msg.contains("SCRAM-SHA-256", ignoreCase = true)) {
                authenticateScram(io, authDb, config.username, password, sha256Mode = false)
              } else {
                throw ex
              }
            }
          }
          MongoAuthMechanism.NONE -> Unit
        }
      }
      return block(io)
    }
  }

  private fun authenticateScram(
    io: OpMsgIo,
    authDb: String,
    username: String,
    password: String,
    sha256Mode: Boolean,
  ) {
    val scram = ScramClient(username, password, sha256Mode = sha256Mode)
    val startReply = io.command(
      authDb,
      linkedMapOf(
        "saslStart" to 1,
        "mechanism" to scram.mechanismName,
        "payload" to scram.clientFirstMessage().toByteArray(StandardCharsets.UTF_8),
      ),
    )
    if (((startReply["ok"] as? Number)?.toDouble() ?: 0.0) == 0.0) {
      error(startReply["errmsg"]?.toString() ?: "MongoDB ${scram.mechanismName} start failed")
    }
    val convId = startReply["conversationId"]
    val serverFirst = String(extractBinary(startReply["payload"]), StandardCharsets.UTF_8)
    val clientFinal = scram.processServerFirst(serverFirst)
    val contReply = io.command(
      authDb,
      linkedMapOf(
        "saslContinue" to 1,
        "conversationId" to convId,
        "payload" to clientFinal.toByteArray(StandardCharsets.UTF_8),
      ),
    )
    if (((contReply["ok"] as? Number)?.toDouble() ?: 0.0) == 0.0) {
      error(contReply["errmsg"]?.toString() ?: "MongoDB ${scram.mechanismName} continue failed")
    }
    val serverFinal = String(extractBinary(contReply["payload"]), StandardCharsets.UTF_8)
    scram.verifyServerFinal(serverFinal)
    if (contReply["done"] != true) {
      io.command(
        authDb,
        linkedMapOf("saslContinue" to 1, "conversationId" to convId, "payload" to ByteArray(0)),
      )
    }
  }

  private fun extractBinary(value: Any?): ByteArray = when (value) {
    is ByteArray -> value
    is String -> Base64.getDecoder().decode(value)
    else -> ByteArray(0)
  }

  private class OpMsgIo(
    private val input: BufferedInputStream,
    private val output: BufferedOutputStream,
    private val requestId: AtomicInteger,
  ) {
    fun command(db: String, body: Map<String, Any?>): Map<String, Any?> {
      val withDb = LinkedHashMap(body)
      withDb["\$db"] = db
      val bson = encodeBsonDocument(withDb)
      val totalLen = 16 + 4 + 1 + bson.size
      val hdr = ByteBuffer.allocate(21).order(ByteOrder.LITTLE_ENDIAN)
      hdr.putInt(totalLen)
      hdr.putInt(requestId.getAndIncrement())
      hdr.putInt(0) // responseTo
      hdr.putInt(2013) // OP_MSG
      hdr.putInt(0) // flagBits
      hdr.put(0) // section kind 0 (single document)
      output.write(hdr.array())
      output.write(bson)
      output.flush()

      val respHdr = input.readNBytes(16)
      if (respHdr.size < 16) error("MongoDB connection closed")
      val rbb = ByteBuffer.wrap(respHdr).order(ByteOrder.LITTLE_ENDIAN)
      val respLen = rbb.int
      rbb.int // reqId
      rbb.int // responseTo
      val opCode = rbb.int
      if (respLen < 21 || respLen > 64 * 1024 * 1024) error("Invalid MongoDB response length: $respLen")
      val bodyLen = respLen - 16
      val bodyBytes = input.readNBytes(bodyLen)
      if (bodyBytes.size < bodyLen) error("Truncated MongoDB response")
      if (opCode != 2013) error("Unexpected MongoDB opCode: $opCode")
      // Skip flagBits(4) + section kind(1)
      return decodeBsonDocument(bodyBytes, 5).first
    }
  }

  companion object {
    private const val OBJECT_ID_KEY = "\$oid"
    private val OBJECT_ID_PATTERN = Regex("[0-9a-fA-F]{24}")

    private fun encodeBsonDocument(doc: Map<String, Any?>): ByteArray {
      val body = ByteArrayOutputStream()
      for ((key, value) in doc) {
        val keyBytes = key.toByteArray(StandardCharsets.UTF_8)
        when (value) {
          null -> {
            body.write(0x0A)
            body.write(keyBytes); body.write(0)
          }
          is Boolean -> {
            body.write(0x08)
            body.write(keyBytes); body.write(0)
            body.write(if (value) 1 else 0)
          }
          is Int -> {
            body.write(0x10)
            body.write(keyBytes); body.write(0)
            body.write(le32(value))
          }
          is Long -> {
            body.write(0x12)
            body.write(keyBytes); body.write(0)
            body.write(le64(value))
          }
          is Double -> {
            body.write(0x01)
            body.write(keyBytes); body.write(0)
            body.write(le64(java.lang.Double.doubleToRawLongBits(value)))
          }
          is String -> {
            val s = value.toByteArray(StandardCharsets.UTF_8)
            body.write(0x02)
            body.write(keyBytes); body.write(0)
            body.write(le32(s.size + 1))
            body.write(s); body.write(0)
          }
          is ByteArray -> {
            body.write(0x05)
            body.write(keyBytes); body.write(0)
            body.write(le32(value.size))
            body.write(0x00) // generic binary subtype
            body.write(value)
          }
          is Map<*, *> if objectIdHex(value) != null -> {
            body.write(0x07)
            body.write(keyBytes); body.write(0)
            body.write(HexFormat.of().parseHex(objectIdHex(value)))
          }
          is Map<*, *> -> {
            @Suppress("UNCHECKED_CAST")
            val nested = encodeBsonDocument(value as Map<String, Any?>)
            body.write(0x03)
            body.write(keyBytes); body.write(0)
            body.write(nested)
          }
          is List<*> -> {
            val arrDoc = LinkedHashMap<String, Any?>()
            value.forEachIndexed { idx, item -> arrDoc[idx.toString()] = item }
            val nested = encodeBsonDocument(arrDoc)
            body.write(0x04)
            body.write(keyBytes); body.write(0)
            body.write(nested)
          }
          else -> {
            val s = value.toString().toByteArray(StandardCharsets.UTF_8)
            body.write(0x02)
            body.write(keyBytes); body.write(0)
            body.write(le32(s.size + 1))
            body.write(s); body.write(0)
          }
        }
      }
      body.write(0)
      val payload = body.toByteArray()
      val out = ByteArrayOutputStream(4 + payload.size)
      out.write(le32(4 + payload.size))
      out.write(payload)
      return out.toByteArray()
    }

    private fun decodeBsonDocument(buf: ByteArray, start: Int): Pair<Map<String, Any?>, Int> {
      val bb = ByteBuffer.wrap(buf, start, buf.size - start).order(ByteOrder.LITTLE_ENDIAN)
      val docLen = bb.int
      val end = start + docLen
      var off = start + 4
      val map = LinkedHashMap<String, Any?>()
      while (off < end - 1) {
        val type = buf[off++].toInt() and 0xFF
        val keyEnd = indexOfZero(buf, off)
        val key = String(buf, off, keyEnd - off, StandardCharsets.UTF_8)
        off = keyEnd + 1
        when (type) {
          0x01 -> { map[key] = ByteBuffer.wrap(buf, off, 8).order(ByteOrder.LITTLE_ENDIAN).double; off += 8 }
          0x02, 0x0E -> {
            val len = ByteBuffer.wrap(buf, off, 4).order(ByteOrder.LITTLE_ENDIAN).int
            off += 4
            map[key] = String(buf, off, (len - 1).coerceAtLeast(0), StandardCharsets.UTF_8)
            off += len
          }
          0x03 -> {
            val (nested, next) = decodeBsonDocument(buf, off)
            map[key] = nested
            off = next
          }
          0x04 -> {
            val (nested, next) = decodeBsonDocument(buf, off)
            map[key] = nested.values.toList()
            off = next
          }
          0x05 -> {
            val len = ByteBuffer.wrap(buf, off, 4).order(ByteOrder.LITTLE_ENDIAN).int
            off += 5 // len + subtype
            map[key] = buf.copyOfRange(off, off + len)
            off += len
          }
          0x07 -> { // ObjectId
            map[key] = mapOf(OBJECT_ID_KEY to HexFormat.of().formatHex(buf, off, off + 12))
            off += 12
          }
          0x08 -> { map[key] = buf[off++] != 0.toByte() }
          0x09 -> { map[key] = ByteBuffer.wrap(buf, off, 8).order(ByteOrder.LITTLE_ENDIAN).long; off += 8 }
          0x0A -> { map[key] = null }
          0x0B -> { // Regex (pattern + options cstrings)
            val patEnd = indexOfZero(buf, off)
            val pattern = String(buf, off, patEnd - off, StandardCharsets.UTF_8)
            val optEnd = indexOfZero(buf, patEnd + 1)
            val options = String(buf, patEnd + 1, optEnd - (patEnd + 1), StandardCharsets.UTF_8)
            map[key] = "/$pattern/$options"
            off = optEnd + 1
          }
          0x10 -> { map[key] = ByteBuffer.wrap(buf, off, 4).order(ByteOrder.LITTLE_ENDIAN).int; off += 4 }
          0x11, 0x12 -> { map[key] = ByteBuffer.wrap(buf, off, 8).order(ByteOrder.LITTLE_ENDIAN).long; off += 8 }
          0x13 -> { // Decimal128 (16 bytes)
            map[key] = buf.copyOfRange(off, off + 16).joinToString("") { "%02x".format(it) }
            off += 16
          }
          else -> error("Unsupported BSON type 0x${type.toString(16)} for field '$key'")
        }
      }
      return map to end
    }

    /** Extended JSON writes an ObjectId as `{ "$oid": "<24 hex digits>" }`. */
    private fun objectIdHex(value: Map<*, *>): String? =
      (value[OBJECT_ID_KEY] as? String)?.takeIf { value.size == 1 && OBJECT_ID_PATTERN.matches(it) }

    private fun le32(v: Int): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()
    private fun le64(v: Long): ByteArray = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array()
    private fun indexOfZero(buf: ByteArray, from: Int): Int {
      for (i in from until buf.size) if (buf[i] == 0.toByte()) return i
      return buf.size
    }

    private fun toJson(value: Any?, depth: Int): String = when (value) {
      null -> "null"
      is Boolean, is Number -> value.toString()
      is ByteArray -> "\"${Base64.getEncoder().encodeToString(value)}\""
      is String -> "\"${escapeJson(value)}\""
      is List<*> -> value.joinToString(", ", "[", "]") { toJson(it, depth + 1) }
      is Map<*, *> -> {
        if (value.isEmpty()) "{}"
        else value.entries.joinToString(", ", "{ ", " }") { (k, v) -> "\"${escapeJson(k.toString())}\": ${toJson(v, depth + 1)}" }
      }
      else -> "\"${escapeJson(value.toString())}\""
    }

    private fun escapeJson(s: String): String = buildString(s.length) {
      for (ch in s) when (ch) {
        '\\' -> append("\\\\")
        '"' -> append("\\\"")
        '\n' -> append("\\n")
        '\r' -> append("\\r")
        '\t' -> append("\\t")
        else -> append(ch)
      }
    }

    private fun parseJsonObject(input: String): Map<String, Any?> {
      val parser = MiniJsonParser(input)
      val value = parser.parseValue()
      @Suppress("UNCHECKED_CAST")
      return value as? Map<String, Any?> ?: error("MongoDB command must be a JSON object, e.g. { \"find\": \"users\", \"limit\": 20 }")
    }
  }

  private class MiniJsonParser(private val s: String) {
    private var i = 0

    fun parseValue(): Any? {
      skipWs()
      if (i >= s.length) error("Unexpected end of JSON")
      return when (val ch = s[i]) {
        '{' -> parseObject()
        '[' -> parseArray()
        '"' -> parseString()
        't' -> { expect("true"); true }
        'f' -> { expect("false"); false }
        'n' -> { expect("null"); null }
        '-', in '0'..'9' -> parseNumber()
        else -> error("Unexpected character '$ch' at index $i")
      }
    }

    private fun parseObject(): Map<String, Any?> {
      i++ // {
      val map = LinkedHashMap<String, Any?>()
      skipWs()
      if (i < s.length && s[i] == '}') { i++; return map }
      while (true) {
        skipWs()
        val key = parseString()
        skipWs()
        if (i >= s.length || s[i] != ':') error("Expected ':' at index $i")
        i++
        map[key] = parseValue()
        skipWs()
        if (i >= s.length) error("Unterminated JSON object")
        if (s[i] == '}') { i++; return map }
        if (s[i] != ',') error("Expected ',' at index $i")
        i++
      }
    }

    private fun parseArray(): List<Any?> {
      i++ // [
      val list = mutableListOf<Any?>()
      skipWs()
      if (i < s.length && s[i] == ']') { i++; return list }
      while (true) {
        list.add(parseValue())
        skipWs()
        if (i >= s.length) error("Unterminated JSON array")
        if (s[i] == ']') { i++; return list }
        if (s[i] != ',') error("Expected ',' at index $i")
        i++
      }
    }

    private fun parseString(): String {
      if (s[i] != '"') error("Expected '\"' at index $i")
      i++
      val sb = StringBuilder()
      while (i < s.length) {
        val ch = s[i++]
        if (ch == '"') return sb.toString()
        if (ch == '\\' && i < s.length) {
          when (val esc = s[i++]) {
            '\\' -> sb.append('\\')
            '"' -> sb.append('"')
            'n' -> sb.append('\n')
            'r' -> sb.append('\r')
            't' -> sb.append('\t')
            'b' -> sb.append('\b')
            'f' -> sb.append('\u000C')
            '/' -> sb.append('/')
            'u' -> {
              if (i + 4 > s.length) error("Truncated unicode escape at index $i")
              val hex = s.substring(i, i + 4)
              sb.append(hex.toInt(16).toChar())
              i += 4
            }
            else -> sb.append(esc)
          }
        } else {
          sb.append(ch)
        }
      }
      error("Unterminated JSON string")
    }

    private fun parseNumber(): Number {
      val start = i
      if (s[i] == '-') i++
      while (i < s.length && s[i].isDigit()) i++
      var isFloat = false
      if (i < s.length && s[i] == '.') { isFloat = true; i++; while (i < s.length && s[i].isDigit()) i++ }
      if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
        isFloat = true; i++
        if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
        while (i < s.length && s[i].isDigit()) i++
      }
      val text = s.substring(start, i)
      return if (isFloat) text.toDouble() else text.toLongOrNull()?.let { l -> if (l in Int.MIN_VALUE..Int.MAX_VALUE) l.toInt() else l } ?: text.toDouble()
    }

    private fun expect(token: String) {
      if (!s.startsWith(token, i)) error("Expected '$token' at index $i")
      i += token.length
    }

    private fun skipWs() {
      while (i < s.length && s[i].isWhitespace()) i++
    }
  }
}
