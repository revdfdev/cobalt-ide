package dev.cobalt.db.client

import dev.cobalt.db.model.CONNECT_TIMEOUT_MS
import dev.cobalt.db.model.DbClient
import dev.cobalt.db.model.DbConnectionConfig
import dev.cobalt.db.model.DbQueryResult
import dev.cobalt.db.model.MAX_RESULT_ROWS
import dev.cobalt.db.model.READ_TIMEOUT_MS
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

/**
 * Pure-Kotlin PostgreSQL wire protocol v3 client.
 * Supports SSLRequest TLS upgrade, cleartext, MD5, and SCRAM-SHA-256 authentication.
 */
class PostgresWireClient : DbClient {
  override fun listItems(config: DbConnectionConfig, password: String): List<String> {
    val result = execute(
      config,
      password,
      "SELECT table_schema || '.' || table_name FROM information_schema.tables " +
        "WHERE table_schema NOT IN ('pg_catalog', 'information_schema') ORDER BY 1 LIMIT 200;",
    )
    return result.rows.mapNotNull { it.firstOrNull() }
  }

  override fun defaultQueryForItem(config: DbConnectionConfig, item: String): String {
    val qualified = item.split('.').joinToString(".") { "\"${it.replace("\"", "\"\"")}\"" }
    return "SELECT * FROM $qualified;"
  }

  override fun execute(config: DbConnectionConfig, password: String, query: String): DbQueryResult {
    val start = System.nanoTime()
    return open(config, password) { input, output ->
      val qBytes = query.toByteArray(StandardCharsets.UTF_8)
      output.writeByte('Q'.code)
      output.writeInt(4 + qBytes.size + 1)
      output.write(qBytes)
      output.writeByte(0)
      output.flush()

      val columns = mutableListOf<String>()
      val rows = mutableListOf<List<String>>()
      var commandTag = ""
      var errorMsg: String? = null

      while (true) {
        val (type, payload) = readMessage(input)
        when (type) {
          'T' -> {
            columns.clear()
            val count = readInt16(payload, 0)
            var off = 2
            repeat(count) {
              val end = payload.indexOfZero(off)
              columns.add(String(payload, off, end - off, StandardCharsets.UTF_8))
              off = end + 1 + 18 // null + tableOid(4) + attr(2) + typeOid(4) + typeSize(2) + typeMod(4) + fmt(2)
            }
          }
          'D' -> {
            if (rows.size < MAX_RESULT_ROWS) {
              val count = readInt16(payload, 0)
              var off = 2
              val row = ArrayList<String>(count)
              repeat(count) {
                val colLen = readInt32(payload, off)
                off += 4
                if (colLen < 0) {
                  row.add("NULL")
                } else {
                  row.add(String(payload, off, colLen, StandardCharsets.UTF_8))
                  off += colLen
                }
              }
              rows.add(row)
            }
          }
          'C' -> {
            val end = payload.indexOfZero(0)
            commandTag = String(payload, 0, end, StandardCharsets.UTF_8)
          }
          'E' -> errorMsg = parseErrorMessage(payload)
          'Z' -> break
          else -> Unit // Ignore Notice/ParameterStatus/EmptyQueryResponse
        }
      }

      if (errorMsg != null) error(errorMsg)
      val elapsed = (System.nanoTime() - start) / 1_000_000
      if (columns.isEmpty()) {
        DbQueryResult(listOf("status"), listOf(listOf(commandTag.ifBlank { "OK" })), commandTag, elapsed)
      } else {
        DbQueryResult(columns, rows, commandTag, elapsed)
      }
    }
  }

  private fun <T> open(config: DbConnectionConfig, password: String, block: (DataInputStream, DataOutputStream) -> T): T {
    val rawSocket = Socket()
    rawSocket.connect(InetSocketAddress(config.host, config.port), CONNECT_TIMEOUT_MS)
    rawSocket.soTimeout = READ_TIMEOUT_MS
    val socket = try {
      if (config.useTls) {
        val out = DataOutputStream(rawSocket.getOutputStream())
        out.writeInt(8)
        out.writeInt(80877103) // SSLRequest code
        out.flush()
        val resp = rawSocket.getInputStream().read()
        if (resp != 'S'.code) {
          error("PostgreSQL server refused SSL connection")
        }
        rawSocket.startTls(config.host, config.port)
      } else {
        rawSocket
      }
    } catch (ex: Throwable) {
      runCatching { rawSocket.close() }
      throw ex
    }

    socket.use { s ->
      val input = DataInputStream(BufferedInputStream(s.getInputStream()))
      val output = DataOutputStream(BufferedOutputStream(s.getOutputStream()))

      // StartupMessage (protocol 3.0)
      val startup = ByteArrayOutputStream()
      val sOut = DataOutputStream(startup)
      sOut.writeInt(196608) // 3.0
      writeCString(sOut, "user")
      writeCString(sOut, config.username)
      if (config.database.isNotBlank()) {
        writeCString(sOut, "database")
        writeCString(sOut, config.database)
      }
      sOut.writeByte(0)
      val startupBytes = startup.toByteArray()
      output.writeInt(4 + startupBytes.size)
      output.write(startupBytes)
      output.flush()

      authenticate(config, password, s.inetAddress, input, output)

      try {
        return block(input, output)
      } finally {
        runCatching {
          output.writeByte('X'.code)
          output.writeInt(4)
          output.flush()
        }
      }
    }
  }

  private fun authenticate(
    config: DbConnectionConfig,
    password: String,
    peer: InetAddress,
    input: DataInputStream,
    output: DataOutputStream,
  ) {
    val username = config.username
    var scram: ScramSha256Client? = null
    while (true) {
      val (type, payload) = readMessage(input)
      when (type) {
        'R' -> when (val code = readInt32(payload, 0)) {
          0 -> Unit // AuthenticationOk
          3 -> { // Cleartext
            requireCleartextAllowed("PostgreSQL", config.useTls, config.host, peer)
            sendPasswordMessage(output, password)
          }
          5 -> {
            val salt = payload.copyOfRange(4, 8)
            sendPasswordMessage(output, md5Password(username, password, salt))
          }
          10 -> { // AuthenticationSASL
            val client = ScramSha256Client(username, password)
            scram = client
            val firstBytes = client.clientFirstMessage().toByteArray(StandardCharsets.UTF_8)
            val mech = "SCRAM-SHA-256".toByteArray(StandardCharsets.UTF_8)
            output.writeByte('p'.code)
            output.writeInt(4 + mech.size + 1 + 4 + firstBytes.size)
            output.write(mech)
            output.writeByte(0)
            output.writeInt(firstBytes.size)
            output.write(firstBytes)
            output.flush()
          }
          11 -> { // AuthenticationSASLContinue
            val serverFirst = String(payload, 4, payload.size - 4, StandardCharsets.UTF_8)
            val clientFinal = (scram ?: error("Unexpected SASLContinue")).processServerFirst(serverFirst)
            val finalBytes = clientFinal.toByteArray(StandardCharsets.UTF_8)
            output.writeByte('p'.code)
            output.writeInt(4 + finalBytes.size)
            output.write(finalBytes)
            output.flush()
          }
          12 -> { // AuthenticationSASLFinal
            val serverFinal = String(payload, 4, payload.size - 4, StandardCharsets.UTF_8)
            (scram ?: error("Unexpected SASLFinal")).verifyServerFinal(serverFinal)
          }
          else -> error("Unsupported PostgreSQL auth method: $code")
        }
        'E' -> error(parseErrorMessage(payload))
        'Z' -> return
        else -> Unit
      }
    }
  }

  private fun readMessage(input: DataInputStream): Pair<Char, ByteArray> {
    val type = input.readByte().toInt().toChar()
    val len = input.readInt()
    if (len < 4 || len > 64 * 1024 * 1024) error("Invalid PostgreSQL message length: $len")
    val payloadLen = len - 4
    val payload = input.readNBytes(payloadLen)
    if (payload.size < payloadLen) error("Truncated PostgreSQL message")
    return type to payload
  }

  private fun sendPasswordMessage(output: DataOutputStream, value: String) {
    val bytes = value.toByteArray(StandardCharsets.UTF_8)
    output.writeByte('p'.code)
    output.writeInt(4 + bytes.size + 1)
    output.write(bytes)
    output.writeByte(0)
    output.flush()
  }

  private fun md5Password(user: String, pass: String, salt: ByteArray): String {
    val md5 = MessageDigest.getInstance("MD5")
    val inner = md5.digest((pass + user).toByteArray(StandardCharsets.UTF_8)).toHex()
    md5.reset()
    md5.update(inner.toByteArray(StandardCharsets.UTF_8))
    md5.update(salt)
    return "md5" + md5.digest().toHex()
  }

  private fun parseErrorMessage(payload: ByteArray): String {
    val parts = mutableMapOf<Char, String>()
    var i = 0
    while (i < payload.size && payload[i] != 0.toByte()) {
      val code = payload[i].toInt().toChar()
      val end = payload.indexOfZero(i + 1)
      parts[code] = String(payload, i + 1, end - (i + 1), StandardCharsets.UTF_8)
      i = end + 1
    }
    return parts['M'] ?: "PostgreSQL error"
  }

  private fun writeCString(out: DataOutputStream, text: String) {
    out.write(text.toByteArray(StandardCharsets.UTF_8))
    out.writeByte(0)
  }

  private fun readInt16(buf: ByteArray, off: Int): Int =
    ((buf[off].toInt() and 0xFF) shl 8) or (buf[off + 1].toInt() and 0xFF)

  private fun readInt32(buf: ByteArray, off: Int): Int =
    ((buf[off].toInt() and 0xFF) shl 24) or
      ((buf[off + 1].toInt() and 0xFF) shl 16) or
      ((buf[off + 2].toInt() and 0xFF) shl 8) or
      (buf[off + 3].toInt() and 0xFF)

  private fun ByteArray.indexOfZero(from: Int): Int {
    for (i in from until size) {
      if (this[i] == 0.toByte()) return i
    }
    return size
  }

  private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
