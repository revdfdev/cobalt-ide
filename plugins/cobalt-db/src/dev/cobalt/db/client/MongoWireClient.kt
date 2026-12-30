package dev.cobalt.db.client

import dev.cobalt.db.model.CONNECT_TIMEOUT_MS
import dev.cobalt.db.model.DbClient
import dev.cobalt.db.model.DbConnectionConfig
import dev.cobalt.db.model.DbItem
import dev.cobalt.db.model.DbQueryResult
import dev.cobalt.db.model.MAX_RESULT_ROWS
import dev.cobalt.db.model.MongoAuthMechanism
import dev.cobalt.db.model.READ_TIMEOUT_MS
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * MongoDB client for the OP_MSG wire protocol, with SCRAM-SHA-256 and SCRAM-SHA-1 authentication.
 */
internal class MongoWireClient : DbClient {
  private val requestId = AtomicInteger(1)

  override fun listDatabases(config: DbConnectionConfig, password: String): List<String> =
    session(config.copy(database = "admin"), password) { session ->
      val reply = session.command(linkedMapOf("listDatabases" to 1, "nameOnly" to true))
      (reply["databases"] as List<*>).map { (it as Map<*, *>)["name"].toString() }.sorted()
    }

  override fun listItems(config: DbConnectionConfig, password: String): List<DbItem> =
    session(config, password) { session ->
      session.documents(linkedMapOf("listCollections" to 1, "nameOnly" to true, "authorizedCollections" to true), Int.MAX_VALUE)
        .map { DbItem(it["name"].toString(), isView = it["type"] == "view") }
        .sortedBy { it.name }
    }

  override fun defaultQueryForItem(config: DbConnectionConfig, item: String): String =
    ExtendedJson.compact(linkedMapOf("find" to item, "filter" to emptyMap<String, Any?>()))

  override fun execute(config: DbConnectionConfig, password: String, query: String): DbQueryResult {
    val command = ExtendedJson.parseDocument(query)
    val start = System.nanoTime()
    val reply = session(config, password) { it.command(command) }
    val elapsed = (System.nanoTime() - start) / 1_000_000
    val batch = (reply["cursor"] as? Map<*, *>)?.get("firstBatch") as? List<*>
    @Suppress("UNCHECKED_CAST")
    val documents = if (batch == null) listOf(reply) else batch as List<Map<String, Any?>>
    return toResult(documents.take(MAX_RESULT_ROWS), elapsed)
  }

  /** Runs all commands of [block] on one connection. */
  fun <T> session(config: DbConnectionConfig, password: String, block: (MongoSession) -> T): T =
    open(config, password) { io -> block(MongoSession(config.database.ifBlank { "admin" }, io::command)) }

  private fun <T> open(config: DbConnectionConfig, password: String, block: (OpMsgIo) -> T): T =
    if (config.useSrv) openPrimary(config, password, block) else openServer(config, password, block)

  /** Finds the server of a replica set that accepts writes, or a router of a sharded cluster. */
  private fun <T> openPrimary(config: DbConnectionConfig, password: String, block: (OpMsgIo) -> T): T {
    val record = resolveMongoSrv(config.host)
    val known = PRIMARY_BY_HOST[config.host]
    val authSource = config.authSource.ifBlank { record.authSource.orEmpty() }
    var problem: IOException? = null
    for (server in record.servers.sortedByDescending { it == known }) {
      val serverConfig = config.copy(host = server.first, port = server.second, useTls = true, useSrv = false, authSource = authSource)
      val socket = try {
        connect(serverConfig)
      }
      catch (e: IOException) {
        problem = e
        continue
      }
      socket.use {
        val io = ioOf(it)
        val hello = io.command("admin", mapOf("hello" to 1))
        if (hello["isWritablePrimary"] == true || hello["msg"] == "isdbgrid") {
          PRIMARY_BY_HOST[config.host] = server
          authenticate(io, serverConfig, password)
          return block(io)
        }
      }
    }
    throw problem ?: IllegalStateException("No server of \"${config.host}\" accepts writes now")
  }

  private fun <T> openServer(config: DbConnectionConfig, password: String, block: (OpMsgIo) -> T): T =
    connect(config).use { socket ->
      val io = ioOf(socket)
      authenticate(io, config, password)
      block(io)
    }

  private fun ioOf(socket: Socket) = OpMsgIo(BufferedInputStream(socket.getInputStream()), BufferedOutputStream(socket.getOutputStream()), requestId)

  private fun connect(config: DbConnectionConfig): Socket {
    val rawSocket = Socket()
    try {
      rawSocket.connect(InetSocketAddress(config.host, config.port), CONNECT_TIMEOUT_MS)
      rawSocket.soTimeout = READ_TIMEOUT_MS
      return if (config.useTls) rawSocket.startTls(config.host, config.port) else rawSocket
    }
    catch (ex: Throwable) {
      runCatching { rawSocket.close() }
      throw ex
    }
  }

  private fun authenticate(io: OpMsgIo, config: DbConnectionConfig, password: String) {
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
    val serverFirst = String(payloadOf(startReply["payload"]), StandardCharsets.UTF_8)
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
    val serverFinal = String(payloadOf(contReply["payload"]), StandardCharsets.UTF_8)
    scram.verifyServerFinal(serverFinal)
    if (contReply["done"] != true) {
      io.command(
        authDb,
        linkedMapOf("saslContinue" to 1, "conversationId" to convId, "payload" to ByteArray(0)),
      )
    }
  }

  private fun payloadOf(value: Any?): ByteArray = Bson.binaryBytes(value) ?: ByteArray(0)

  private class OpMsgIo(
    private val input: BufferedInputStream,
    private val output: BufferedOutputStream,
    private val requestId: AtomicInteger,
  ) {
    fun command(db: String, body: Map<String, Any?>): Map<String, Any?> {
      val withDb = LinkedHashMap(body)
      withDb["\$db"] = db
      val bson = Bson.encode(withDb)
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
      return Bson.decode(bodyBytes, 5)
    }
  }

  companion object {
    /** The server that accepted writes the last time, for each address. It is only a hint, because the primary can move. */
    private val PRIMARY_BY_HOST = ConcurrentHashMap<String, Pair<String, Int>>()

    fun toResult(documents: List<Map<String, Any?>>, elapsedMs: Long): DbQueryResult {
      val columns = documents.flatMapTo(LinkedHashSet()) { it.keys }.toList()
      val rows = documents.map { document -> columns.map { if (it in document) ExtendedJson.compact(document[it]) else "" } }
      return DbQueryResult(columns, rows, elapsedMs = elapsedMs, rawText = ExtendedJson.pretty(documents))
    }
  }
}

/** One authenticated connection to the database [database]. */
internal class MongoSession(private val database: String, private val send: (String, Map<String, Any?>) -> Map<String, Any?>) {
  fun command(body: Map<String, Any?>): Map<String, Any?> {
    val reply = send(database, body)
    if ((reply["ok"] as? Number)?.toDouble() != 1.0) error(reply["errmsg"]?.toString() ?: "MongoDB command failed")
    val writeError = (reply["writeErrors"] as? List<*>)?.firstOrNull() as? Map<*, *>
    if (writeError != null) error(writeError["errmsg"].toString())
    return reply
  }

  /** Reads all batches of a command that returns a cursor, up to [limit] documents. */
  fun documents(body: Map<String, Any?>, limit: Int): List<Map<String, Any?>> {
    val result = ArrayList<Map<String, Any?>>()
    var cursor = command(body)["cursor"] as Map<*, *>
    val collection = cursor["ns"].toString().substringAfter('.')
    var batch = cursor["firstBatch"]
    while (true) {
      @Suppress("UNCHECKED_CAST")
      result.addAll(batch as List<Map<String, Any?>>)
      val id = cursor["id"] as Long
      if (id == 0L) return result.take(limit)
      if (result.size >= limit) {
        command(linkedMapOf("killCursors" to collection, "cursors" to listOf(id)))
        return result.take(limit)
      }
      cursor = command(linkedMapOf("getMore" to id, "collection" to collection))["cursor"] as Map<*, *>
      batch = cursor["nextBatch"]
    }
  }
}
