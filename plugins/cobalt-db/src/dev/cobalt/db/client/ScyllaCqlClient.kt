package dev.cobalt.db.client

import dev.cobalt.db.model.CONNECT_TIMEOUT_MS
import dev.cobalt.db.model.DbClient
import dev.cobalt.db.model.DbColumn
import dev.cobalt.db.model.DbConnectionConfig
import dev.cobalt.db.model.DbItem
import dev.cobalt.db.model.DbQueryResult
import dev.cobalt.db.model.MAX_RESULT_ROWS
import dev.cobalt.db.model.READ_TIMEOUT_MS
import dev.cobalt.db.model.firstColumn
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets

private const val MAX_TYPE_DEPTH = 64
private const val MAX_COLUMNS = 32_768

/**
 * Pure-Kotlin CQL native binary protocol v4 client for ScyllaDB and Cassandra.
 * Supports STARTUP, PLAIN SASL authentication, TLS, and QUERY / ROWS decoding.
 */
class ScyllaCqlClient : DbClient {
  override fun listDatabases(config: DbConnectionConfig, password: String): List<String> =
    execute(config, password, "SELECT keyspace_name FROM system_schema.keyspaces").firstColumn().sorted()

  override fun listItems(config: DbConnectionConfig, password: String): List<DbItem> {
    val keyspace = config.database.trim().replace("'", "''")
    val tables = execute(config, password, "SELECT table_name FROM system_schema.tables WHERE keyspace_name = '$keyspace'").firstColumn()
    val views = execute(config, password, "SELECT view_name FROM system_schema.views WHERE keyspace_name = '$keyspace'").firstColumn()
    return (tables.map { DbItem(it) } + views.map { DbItem(it, isView = true) }).sortedBy { it.name }
  }

  override fun listColumns(config: DbConnectionConfig, password: String, item: String): List<DbColumn> {
    val keyspace = config.database.trim().replace("'", "''")
    val table = item.replace("'", "''")
    return execute(config, password, "SELECT column_name, type FROM system_schema.columns WHERE keyspace_name = '$keyspace' AND table_name = '$table'")
      .rows.map { (name, type) -> DbColumn(name.orEmpty(), type.orEmpty()) }
  }

  override fun defaultQueryForItem(config: DbConnectionConfig, item: String): String =
    "SELECT * FROM ${quoteCql(config.database.ifBlank { "system" })}.${quoteCql(item)} LIMIT 50;"

  override fun execute(config: DbConnectionConfig, password: String, query: String): DbQueryResult {
    val start = System.nanoTime()
    return open(config, password) { input, output ->
      val qBuf = ByteArrayOutputStream()
      val qOut = DataOutputStream(qBuf)
      writeLongString(qOut, query)
      qOut.writeShort(0x0001) // consistency ONE
      qOut.writeByte(0x00) // flags
      writeFrame(output, 0x07, qBuf.toByteArray()) // QUERY

      val (op, payload) = readFrame(input)
      val elapsed = (System.nanoTime() - start) / 1_000_000
      when (op) {
        0x00 -> error(parseError(payload))
        0x08 -> parseResult(payload, elapsed)
        else -> DbQueryResult(listOf("status"), listOf(listOf("OK")), elapsedMs = elapsed)
      }
    }
  }

  private fun <T> open(config: DbConnectionConfig, password: String, block: (DataInputStream, DataOutputStream) -> T): T {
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
      val input = DataInputStream(BufferedInputStream(s.getInputStream()))
      val output = DataOutputStream(BufferedOutputStream(s.getOutputStream()))

      // STARTUP with CQL_VERSION=3.0.0
      val startup = ByteArrayOutputStream()
      val sOut = DataOutputStream(startup)
      sOut.writeShort(1)
      writeString(sOut, "CQL_VERSION")
      writeString(sOut, "3.0.0")
      writeFrame(output, 0x01, startup.toByteArray())

      val (op, payload) = readFrame(input)
      when (op) {
        0x02 -> Unit // READY
        0x03 -> { // AUTHENTICATE -> PLAIN SASL AUTH_RESPONSE
          requireCleartextAllowed("ScyllaDB", config.useTls, config.host, s.inetAddress)
          val userBytes = config.username.toByteArray(StandardCharsets.UTF_8)
          val passBytes = password.toByteArray(StandardCharsets.UTF_8)
          val token = ByteArrayOutputStream(2 + userBytes.size + passBytes.size).apply {
            write(0); write(userBytes); write(0); write(passBytes)
          }.toByteArray()
          val resp = ByteArrayOutputStream(4 + token.size).apply {
            val out = DataOutputStream(this)
            out.writeInt(token.size)
            out.write(token)
          }.toByteArray()
          writeFrame(output, 0x0F, resp)
          val (authOp, authPayload) = readFrame(input)
          if (authOp == 0x00) error(parseError(authPayload))
          if (authOp != 0x10) error("Unexpected CQL auth opcode: 0x${authOp.toString(16)}")
        }
        0x00 -> error(parseError(payload))
        else -> error("Unexpected CQL startup opcode: 0x${op.toString(16)}")
      }
      return block(input, output)
    }
  }

  private fun parseResult(payload: ByteArray, elapsed: Long): DbQueryResult {
    val bb = ByteBuffer.wrap(payload)
    if (bb.remaining() < 4) error("Truncated CQL RESULT frame")
    return when (val kind = bb.int) {
      0x01 -> DbQueryResult(listOf("status"), listOf(listOf("OK")), elapsedMs = elapsed) // VOID
      0x03 -> { // SET_KEYSPACE
        val ks = readShortString(bb)
        DbQueryResult(listOf("keyspace"), listOf(listOf(ks)), elapsedMs = elapsed)
      }
      0x05 -> DbQueryResult(listOf("status"), listOf(listOf("Schema updated")), elapsedMs = elapsed)
      0x02 -> parseRows(bb, elapsed)
      else -> DbQueryResult(listOf("status"), listOf(listOf("Result kind $kind")), elapsedMs = elapsed)
    }
  }

  private fun parseRows(bb: ByteBuffer, elapsed: Long): DbQueryResult {
    if (bb.remaining() < 8) error("Truncated CQL ROWS metadata")
    val flags = bb.int
    val colCount = bb.int
    if (colCount !in 0..MAX_COLUMNS) error("Invalid CQL column count: $colCount")
    val globalTablesSpec = (flags and 0x0001) != 0
    val hasMorePages = (flags and 0x0002) != 0
    val noMetadata = (flags and 0x0004) != 0
    if (hasMorePages) {
      if (bb.remaining() < 4) error("Truncated CQL paging state length")
      val pageLen = bb.int
      if (pageLen > 0) {
        if (pageLen > bb.remaining()) error("Truncated CQL paging state")
        bb.position(bb.position() + pageLen)
      }
    }
    val columns = ArrayList<String>(colCount)
    val types = ArrayList<CqlType>(colCount)
    if (!noMetadata) {
      if (globalTablesSpec) {
        readShortString(bb) // keyspace
        readShortString(bb) // table
      }
      repeat(colCount) {
        if (!globalTablesSpec) {
          readShortString(bb) // keyspace
          readShortString(bb) // table
        }
        columns.add(readShortString(bb))
        types.add(readType(bb))
      }
    } else {
      repeat(colCount) {
        columns.add("col_$it")
        types.add(CqlType(0x000D)) // varchar fallback
      }
    }
    if (bb.remaining() < 4) error("Truncated CQL row count")
    val rowCount = bb.int
    if (rowCount < 0) error("Invalid CQL row count: $rowCount")
    if (colCount == 0 && rowCount > MAX_RESULT_ROWS) error("Invalid CQL row count: $rowCount")
    val rows = mutableListOf<List<String?>>()
    repeat(rowCount) {
      val row = ArrayList<String?>(colCount)
      for (c in 0 until colCount) {
        if (bb.remaining() < 4) error("Truncated CQL cell length")
        val len = bb.int
        if (len < 0) {
          row.add(null)
        } else {
          if (len > bb.remaining()) error("Truncated CQL cell value")
          val bytes = ByteArray(len)
          bb.get(bytes)
          row.add(cqlText(types[c], bytes))
        }
      }
      if (rows.size < MAX_RESULT_ROWS) rows.add(row)
    }
    return DbQueryResult(columns, rows, elapsedMs = elapsed)
  }

  /** CQL types nest. The server controls the depth, so a limit keeps the recursion off the end of the stack. */
  private fun readType(bb: ByteBuffer, depth: Int = 0): CqlType {
    if (depth > MAX_TYPE_DEPTH) error("CQL type nests too deep")
    val code = bb.short.toInt() and 0xFFFF
    return when (code) {
      0x0000 -> { // custom
        readShortString(bb)
        CqlType(code)
      }
      0x0020, 0x0022 -> CqlType(code, listOf(readType(bb, depth + 1))) // list, set
      0x0021 -> CqlType(code, listOf(readType(bb, depth + 1), readType(bb, depth + 1))) // map
      0x0030 -> { // UDT
        readShortString(bb)
        readShortString(bb)
        val fields = List(bb.short.toInt() and 0xFFFF) { readShortString(bb) to readType(bb, depth + 1) }
        CqlType(code, fields.map { it.second }, fields.map { it.first })
      }
      0x0031 -> CqlType(code, List(bb.short.toInt() and 0xFFFF) { readType(bb, depth + 1) }) // tuple
      else -> CqlType(code)
    }
  }

  private fun writeFrame(output: DataOutputStream, opcode: Int, body: ByteArray) {
    output.writeByte(0x04) // request v4
    output.writeByte(0x00) // flags
    output.writeShort(0) // stream id
    output.writeByte(opcode)
    output.writeInt(body.size)
    output.write(body)
    output.flush()
  }

  private fun readFrame(input: DataInputStream): Pair<Int, ByteArray> {
    val hdr = input.readNBytes(9)
    if (hdr.size < 9) error("CQL connection closed")
    val op = hdr[4].toInt() and 0xFF
    val len = ByteBuffer.wrap(hdr, 5, 4).int
    if (len < 0 || len > 64 * 1024 * 1024) error("Invalid CQL frame length: $len")
    val body = input.readNBytes(len)
    if (body.size < len) error("Truncated CQL frame")
    val flags = hdr[1].toInt()
    val bb = ByteBuffer.wrap(body)
    if ((flags and 0x02) != 0) bb.position(16) // trace id
    if ((flags and 0x08) != 0) repeat(bb.short.toInt() and 0xFFFF) { readShortString(bb) } // warnings
    return op to body.copyOfRange(bb.position(), body.size)
  }

  private fun parseError(payload: ByteArray): String {
    val bb = ByteBuffer.wrap(payload)
    val code = if (bb.remaining() >= 4) bb.int else 0
    val msg = if (bb.remaining() >= 2) readShortString(bb) else "CQL error"
    return "CQL error 0x${code.toString(16)}: $msg"
  }

  private fun writeString(out: DataOutputStream, text: String) {
    val bytes = text.toByteArray(StandardCharsets.UTF_8)
    out.writeShort(bytes.size)
    out.write(bytes)
  }

  private fun writeLongString(out: DataOutputStream, text: String) {
    val bytes = text.toByteArray(StandardCharsets.UTF_8)
    out.writeInt(bytes.size)
    out.write(bytes)
  }

  private fun readShortString(bb: ByteBuffer): String {
    if (bb.remaining() < 2) error("Truncated CQL string length")
    val len = bb.short.toInt() and 0xFFFF
    if (len > bb.remaining()) error("Truncated CQL string value")
    val bytes = ByteArray(len)
    bb.get(bytes)
    return String(bytes, StandardCharsets.UTF_8)
  }
}
