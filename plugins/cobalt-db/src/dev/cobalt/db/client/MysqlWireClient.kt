package dev.cobalt.db.client

import dev.cobalt.db.model.CONNECT_TIMEOUT_MS
import dev.cobalt.db.model.DbClient
import dev.cobalt.db.model.DbColumn
import dev.cobalt.db.model.DbConnectionConfig
import dev.cobalt.db.model.DbItem
import dev.cobalt.db.model.DbKind
import dev.cobalt.db.model.DbQueryResult
import dev.cobalt.db.model.MAX_RESULT_ROWS
import dev.cobalt.db.model.READ_TIMEOUT_MS
import dev.cobalt.db.model.firstColumn
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher

/** Makes a quote the only special character of a text, and makes the server refuse a value that does not fit the column. */
private const val TEXT_MODE = "SET SESSION sql_mode = CONCAT(@@sql_mode, ',NO_BACKSLASH_ESCAPES,STRICT_ALL_TABLES')"

/** The grid shows these values as text, and that can lose bytes. */
private val BYTE_TYPES = setOf(
  "bit", "binary", "varbinary", "tinyblob", "blob", "mediumblob", "longblob", "vector", "geometry", "point", "linestring", "polygon",
  "multipoint", "multilinestring", "multipolygon", "geomcollection", "geometrycollection",
)

/**
 * Pure-Kotlin MySQL client/server protocol v10 client.
 * Supports mysql_native_password, caching_sha2_password, COM_QUERY, and text resultsets.
 */
internal class MysqlWireClient : DbClient, SqlEditing {
  override fun listItems(config: DbConnectionConfig, password: String): List<DbItem> {
    if (config.database.isBlank()) return emptyList()
    return execute(config, password, "SHOW FULL TABLES").rows.map { (name, type) -> DbItem(name.orEmpty(), isView = type.orEmpty().endsWith("VIEW")) }
  }

  override fun listDatabases(config: DbConnectionConfig, password: String): List<String> =
    // The database of the connection can be missing, for example after the user drops it.
    execute(config.copy(database = ""), password, "SHOW DATABASES").firstColumn()

  override fun listColumns(config: DbConnectionConfig, password: String, item: String): List<DbColumn> =
    execute(config, password, "SHOW COLUMNS FROM ${quoteName(DbKind.MYSQL, item)}").rows.map { DbColumn(it[0].orEmpty(), it[1].orEmpty()) }

  override fun defaultQueryForItem(config: DbConnectionConfig, item: String): String = "SELECT * FROM ${quoteName(DbKind.MYSQL, item)};"

  override fun readTable(config: DbConnectionConfig, password: String, item: String): EditableTable {
    val name = sqlLiteral(item)
    var problemKey: String? = null
    var rows = emptyList<List<String?>>()
    open(config, password) { io ->
      query(io, TEXT_MODE, System.nanoTime())
      val table = query(
        io,
        "SELECT t.table_type, e.transactions FROM information_schema.tables t LEFT JOIN information_schema.engines e ON e.engine = t.engine " +
          "WHERE t.table_schema = DATABASE() AND t.table_name = $name",
        System.nanoTime(),
      ).rows.firstOrNull()
      rows = query(
        io,
        "SELECT column_name, column_key = 'PRI', data_type, extra FROM information_schema.columns " +
          "WHERE table_schema = DATABASE() AND table_name = $name ORDER BY ordinal_position",
        System.nanoTime(),
      ).rows
      problemKey = when {
        table?.get(0) != "BASE TABLE" -> "db.table.readonly.view"
        rows.none { it[1] == "1" } -> "db.table.readonly.key"
        table[1] != "YES" -> "db.table.readonly.engine"
        else -> null
      }
    }
    val columns = rows.map { (column, isKey, type, extra) ->
      // The extra text of a normal default is DEFAULT_GENERATED.
      val isComputed = Regex("(VIRTUAL|STORED|PERSISTENT) GENERATED", RegexOption.IGNORE_CASE).containsMatchIn(extra.orEmpty())
      EditColumn(column.orEmpty(), isKey == "1", !isComputed && type.orEmpty().lowercase() !in BYTE_TYPES)
    }
    if (problemKey == null && columns.any { it.isKey && !it.isEditable }) problemKey = "db.table.readonly.key"
    return EditableTable(columns, problemKey)
  }

  // MySQL ignores the case or trailing spaces in many comparisons of texts, but never in a comparison of bytes.
  override fun hasText(column: String, value: String): String =
    "CAST(CAST($column AS CHAR CHARACTER SET utf8mb4) AS BINARY) = CAST(${sqlLiteral(value)} AS BINARY)"

  override fun transaction(config: DbConnectionConfig, password: String, block: ((String) -> Int) -> Unit) {
    open(config, password, countMatchedRows = true) { io ->
      fun run(sql: String) = query(io, sql, System.nanoTime())
      run(TEXT_MODE)
      run("START TRANSACTION")
      // After an error, the end of the connection rolls the transaction back.
      block { run(it).message.substringBefore(' ').toIntOrNull() ?: 0 }
      run("COMMIT")
    }
  }

  override fun execute(config: DbConnectionConfig, password: String, query: String): DbQueryResult {
    val start = System.nanoTime()
    return open(config, password) { io -> query(io, query, start) }
  }

  private fun query(io: PacketIo, query: String, start: Long): DbQueryResult {
    val qBytes = query.toByteArray(StandardCharsets.UTF_8)
    val req = ByteArray(1 + qBytes.size)
    req[0] = 0x03 // COM_QUERY
    System.arraycopy(qBytes, 0, req, 1, qBytes.size)
    io.writePacket(req, 0)

    val first = io.readPacket().data
    val elapsed = (System.nanoTime() - start) / 1_000_000
    if (first.isEmpty()) return DbQueryResult(listOf("status"), listOf(listOf("OK")), elapsedMs = elapsed)
    return when (first[0].toInt() and 0xFF) {
      0x00 -> {
        val (affected, _) = readLenEncInt(first, 1)
        DbQueryResult(listOf("status"), listOf(listOf("$affected row(s) affected")), "$affected row(s) affected", elapsed)
      }
      0xFF -> error(parseErrPacket(first))
      else -> {
        val (colCount, _) = readLenEncInt(first, 0)
        val columns = ArrayList<String>(colCount.toInt())
        repeat(colCount.toInt()) {
          val def = io.readPacket().data
          columns.add(parseColumnName(def))
        }
        // Skip EOF packet (if not CLIENT_DEPRECATE_EOF)
        val sep = io.readPacket().data
        val rows = mutableListOf<List<String?>>()
        var cur = if (sep.isNotEmpty() && (sep[0].toInt() and 0xFF) == 0xFE) io.readPacket().data else sep
        while (true) {
          if (cur.isEmpty()) break
          val header = cur[0].toInt() and 0xFF
          if (header == 0xFE && cur.size < 9) break
          if (header == 0xFF) error(parseErrPacket(cur))
          if (rows.size < MAX_RESULT_ROWS) {
            val row = ArrayList<String?>(columns.size)
            var off = 0
            repeat(columns.size) {
              if (off < cur.size && (cur[off].toInt() and 0xFF) == 0xFB) {
                row.add(null)
                off++
              } else {
                val (len, nextOff) = readLenEncInt(cur, off)
                off = nextOff
                val end = (off + len.toInt()).coerceAtMost(cur.size)
                row.add(String(cur, off, end - off, StandardCharsets.UTF_8))
                off = end
              }
            }
            rows.add(row)
          }
          cur = io.readPacket().data
        }
        DbQueryResult(columns, rows, elapsedMs = elapsed)
      }
    }
  }

  private fun <T> open(config: DbConnectionConfig, password: String, countMatchedRows: Boolean = false, block: (PacketIo) -> T): T {
    val rawSocket = Socket()
    rawSocket.connect(InetSocketAddress(config.host, config.port), CONNECT_TIMEOUT_MS)
    rawSocket.soTimeout = READ_TIMEOUT_MS
    var activeSocket: Socket = rawSocket

    try {
      var io = PacketIo(BufferedInputStream(activeSocket.getInputStream()), BufferedOutputStream(activeSocket.getOutputStream()))
      val handshake = io.readPacket()
      val hs = handshake.data
      if (hs.isEmpty() || hs[0].toInt() != 10) error("Unsupported MySQL protocol version")

      var off = hs.indexOfZero(1) + 1 // server version
      if (off + 8 + 9 + 2 + 1 + 2 + 2 + 11 > hs.size) error("Truncated MySQL HandshakeV10 packet")
      off += 4 // connection id
      val authPart1 = hs.copyOfRange(off, off + 8)
      off += 9 // auth-plugin-data-part-1 + filler
      val capsLower = (hs[off].toInt() and 0xFF) or ((hs[off + 1].toInt() and 0xFF) shl 8)
      off += 2 // capability flags lower
      off += 1 // charset
      off += 2 // status flags
      val capsUpper = (hs[off].toInt() and 0xFF) or ((hs[off + 1].toInt() and 0xFF) shl 8)
      off += 2 // capability flags upper
      val serverCaps = capsLower or (capsUpper shl 16)
      val authDataLen = hs[off].toInt() and 0xFF
      off += 11 // length + 10 reserved
      val part2Len = (authDataLen - 8).coerceAtLeast(13)
      if (off + part2Len > hs.size) error("Truncated MySQL auth-plugin-data in HandshakeV10")
      val authPart2 = hs.copyOfRange(off, off + part2Len)
      val end2 = authPart2.indexOfZero(0)
      val scramble = authPart1 + authPart2.copyOfRange(0, end2)
      off += part2Len
      val pluginName = if (off < hs.size) {
        String(hs, off, hs.indexOfZero(off) - off, StandardCharsets.UTF_8)
      } else {
        "mysql_native_password"
      }

      val clientSsl = 0x00000800
      val caps = 0x00000200 or 0x00008000 or 0x00080000 or (if (config.database.isNotBlank()) 0x00000008 else 0) or
        (if (config.useTls) clientSsl else 0) or (if (countMatchedRows) 0x00000002 else 0)
      var seq = handshake.seq + 1
      if (config.useTls) {
        if ((serverCaps and clientSsl) == 0) error("MySQL server does not support TLS")
        val sslReq = ByteArrayOutputStream()
        writeLe32(sslReq, caps)
        writeLe32(sslReq, 16 * 1024 * 1024) // max packet
        sslReq.write(0x2D) // utf8mb4_general_ci
        sslReq.write(ByteArray(23))
        io.writePacket(sslReq.toByteArray(), seq++)
        activeSocket = rawSocket.startTls(config.host, config.port)
        io = PacketIo(BufferedInputStream(activeSocket.getInputStream()), BufferedOutputStream(activeSocket.getOutputStream()))
      }

      var scrambleInUse = scramble
      val authResp = if (password.isEmpty()) ByteArray(0) else computeAuth(pluginName, password, scramble)
      val out = ByteArrayOutputStream()
      writeLe32(out, caps)
      writeLe32(out, 16 * 1024 * 1024) // max packet
      out.write(0x2D) // utf8mb4_general_ci
      out.write(ByteArray(23))
      out.write(config.username.toByteArray(StandardCharsets.UTF_8))
      out.write(0)
      out.write(authResp.size)
      out.write(authResp)
      if (config.database.isNotBlank()) {
        out.write(config.database.toByteArray(StandardCharsets.UTF_8))
        out.write(0)
      }
      out.write(pluginName.toByteArray(StandardCharsets.UTF_8))
      out.write(0)
      io.writePacket(out.toByteArray(), seq++)

      while (true) {
        val resp = io.readPacket()
        seq = resp.seq + 1
        val d = resp.data
        if (d.isEmpty()) error("Empty MySQL auth response")
        when (d[0].toInt() and 0xFF) {
          0x00 -> break // OK
          0xFF -> error(parseErrPacket(d))
          0x01 -> {
            // caching_sha2_password fast auth / full auth
            if (d.size >= 2 && d[1].toInt() == 3) continue // Fast auth success, read OK next
            if (d.size >= 2 && d[1].toInt() == 4) {
              val secret = password.toByteArray(StandardCharsets.UTF_8) + byteArrayOf(0)
              if (config.useTls) {
                io.writePacket(secret, seq)
              }
              else {
                // Without TLS nobody can prove who sent the key, so the exchange is only for a server on this machine.
                if (!rawSocket.inetAddress.isLoopbackAddress) error("MySQL caching_sha2_password full auth requires TLS enabled")
                io.writePacket(byteArrayOf(0x02), seq)
                val keyPacket = io.readPacket()
                if (keyPacket.data.firstOrNull() != 0x01.toByte()) error("MySQL sent no public key for the password")
                io.writePacket(encryptPassword(secret, scrambleInUse, String(keyPacket.data, 1, keyPacket.data.size - 1, StandardCharsets.US_ASCII)), keyPacket.seq + 1)
              }
            }
          }
          0xFE -> {
            val newPluginEnd = d.indexOfZero(1)
            if (newPluginEnd >= d.size) error("Malformed MySQL auth switch packet")
            val newPlugin = String(d, 1, newPluginEnd - 1, StandardCharsets.UTF_8)
            val scrambleStart = newPluginEnd + 1
            val newScrambleEnd = d.indexOfZero(scrambleStart)
            val newScramble = if (scrambleStart <= newScrambleEnd) d.copyOfRange(scrambleStart, newScrambleEnd) else ByteArray(0)
            scrambleInUse = newScramble
            io.writePacket(computeAuth(newPlugin, password, newScramble), seq)
          }
        }
      }

      return block(io)
    } finally {
      runCatching { activeSocket.close() }
    }
  }

  private fun encryptPassword(secret: ByteArray, scramble: ByteArray, publicKeyPem: String): ByteArray {
    val masked = ByteArray(secret.size) { (secret[it].toInt() xor scramble[it % scramble.size].toInt()).toByte() }
    val encoded = publicKeyPem.lines().filterNot { it.startsWith("-----") }.joinToString("") { it.trim() }
    val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(encoded)))
    return Cipher.getInstance("RSA/ECB/OAEPWithSHA-1AndMGF1Padding").apply { init(Cipher.ENCRYPT_MODE, key) }.doFinal(masked)
  }

  private fun computeAuth(plugin: String, password: String, scramble: ByteArray): ByteArray {
    val pw = password.toByteArray(StandardCharsets.UTF_8)
    return if (plugin == "caching_sha2_password") {
      val sha = MessageDigest.getInstance("SHA-256")
      val stage1 = sha.digest(pw)
      val stage2 = sha.digest(stage1)
      sha.reset()
      sha.update(stage2)
      sha.update(scramble)
      val stage3 = sha.digest()
      ByteArray(stage1.size) { i -> (stage1[i].toInt() xor stage3[i].toInt()).toByte() }
    } else {
      val sha = MessageDigest.getInstance("SHA-1")
      val stage1 = sha.digest(pw)
      val stage2 = sha.digest(stage1)
      sha.reset()
      sha.update(scramble)
      sha.update(stage2)
      val stage3 = sha.digest()
      ByteArray(stage1.size) { i -> (stage1[i].toInt() xor stage3[i].toInt()).toByte() }
    }
  }

  private fun parseColumnName(def: ByteArray): String {
    var off = 0
    repeat(4) { // catalog, schema, table, org_table
      val (len, next) = readLenEncInt(def, off)
      off = next + len.toInt()
    }
    val (nameLen, nameOff) = readLenEncInt(def, off)
    return String(def, nameOff, nameLen.toInt().coerceAtMost(def.size - nameOff), StandardCharsets.UTF_8)
  }

  private fun parseErrPacket(data: ByteArray): String {
    if (data.size < 3) return "MySQL error"
    val code = (data[1].toInt() and 0xFF) or ((data[2].toInt() and 0xFF) shl 8)
    val msgOff = if (data.size > 9 && data[3] == '#'.code.toByte()) 9 else 3
    val msg = String(data, msgOff, (data.size - msgOff).coerceAtLeast(0), StandardCharsets.UTF_8)
    return "MySQL error $code: $msg"
  }

  private fun readLenEncInt(buf: ByteArray, off: Int): Pair<Long, Int> {
    if (off >= buf.size) return 0L to off
    return when (val first = buf[off].toInt() and 0xFF) {
      0xFC -> {
        val v = (buf[off + 1].toLong() and 0xFF) or ((buf[off + 2].toLong() and 0xFF) shl 8)
        v to (off + 3)
      }
      0xFD -> {
        val v = (buf[off + 1].toLong() and 0xFF) or
          ((buf[off + 2].toLong() and 0xFF) shl 8) or
          ((buf[off + 3].toLong() and 0xFF) shl 16)
        v to (off + 4)
      }
      0xFE -> {
        var v = 0L
        for (i in 0 until 8) v = v or ((buf[off + 1 + i].toLong() and 0xFF) shl (8 * i))
        v to (off + 9)
      }
      else -> first.toLong() to (off + 1)
    }
  }

  private fun writeLe32(out: ByteArrayOutputStream, value: Int) {
    out.write(value and 0xFF)
    out.write((value ushr 8) and 0xFF)
    out.write((value ushr 16) and 0xFF)
    out.write((value ushr 24) and 0xFF)
  }

  private fun ByteArray.indexOfZero(from: Int): Int {
    for (i in from until size) if (this[i] == 0.toByte()) return i
    return size
  }

  private data class Packet(val seq: Int, val data: ByteArray)

  private class PacketIo(
    private val input: BufferedInputStream,
    private val output: BufferedOutputStream,
  ) {
    fun readPacket(): Packet {
      val hdr = input.readNBytes(4)
      if (hdr.size < 4) error("MySQL connection closed")
      val len = (hdr[0].toInt() and 0xFF) or
        ((hdr[1].toInt() and 0xFF) shl 8) or
        ((hdr[2].toInt() and 0xFF) shl 16)
      val seq = hdr[3].toInt() and 0xFF
      val data = input.readNBytes(len)
      if (data.size < len) error("Truncated MySQL packet")
      return Packet(seq, data)
    }

    fun writePacket(payload: ByteArray, seq: Int) {
      output.write(payload.size and 0xFF)
      output.write((payload.size ushr 8) and 0xFF)
      output.write((payload.size ushr 16) and 0xFF)
      output.write(seq and 0xFF)
      output.write(payload)
      output.flush()
    }
  }
}
