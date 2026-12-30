package dev.cobalt.db.client

import dev.cobalt.db.model.CONNECT_TIMEOUT_MS
import dev.cobalt.db.model.DbClient
import dev.cobalt.db.model.DbConnectionConfig
import dev.cobalt.db.model.DbItem
import dev.cobalt.db.model.DbQueryResult
import dev.cobalt.db.model.MAX_RESULT_ROWS
import dev.cobalt.db.model.READ_TIMEOUT_MS
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets

/**
 * Pure-Kotlin RESP2 client for Redis and DragonflyDB.
 * Uses SCAN (never KEYS *) to browse keys safely.
 */
class RedisRespClient : DbClient {
  override fun listItems(config: DbConnectionConfig, password: String): List<DbItem> {
    return open(config, password) { io ->
      val keys = mutableListOf<String>()
      var cursor = "0"
      var iterations = 0
      while (keys.size < 200 && iterations < 10) {
        iterations++
        val reply = io.command("SCAN", cursor, "COUNT", "50")
        val arr = reply as? List<*> ?: break
        cursor = arr.getOrNull(0)?.toString() ?: "0"
        val batch = arr.getOrNull(1) as? List<*> ?: emptyList<Any>()
        for (item in batch) {
          if (item != null && keys.size < 200) {
            keys.add(item.toString())
          }
        }
        if (cursor == "0") break
      }
      keys.map { DbItem(it) }
    }
  }

  override fun defaultQueryForItem(config: DbConnectionConfig, item: String): String {
    return "GET ${quoteArg(item)}"
  }

  override fun openQueryForItem(config: DbConnectionConfig, password: String, item: String): String {
    val key = quoteArg(item)
    // A large key can hold millions of values, so each command reads only the first ones.
    return when (val type = open(config, password) { it.command("TYPE", item) }) {
      "hash" -> "HSCAN $key 0 COUNT 100"
      "set" -> "SSCAN $key 0 COUNT 100"
      "list" -> "LRANGE $key 0 99"
      "zset" -> "ZRANGE $key 0 99 WITHSCORES"
      "stream" -> "XRANGE $key - + COUNT 100"
      "ReJSON-RL" -> "JSON.GET $key"
      is RespError -> error(type.message)
      else -> defaultQueryForItem(config, item)
    }
  }

  override fun execute(config: DbConnectionConfig, password: String, query: String): DbQueryResult {
    val start = System.nanoTime()
    val tokens = tokenize(query)
    if (tokens.isEmpty()) {
      return DbQueryResult(listOf("result"), emptyList(), "Empty command", 0)
    }
    if (tokens[0].equals("KEYS", ignoreCase = true)) {
      error("KEYS is disabled in Cobalt DB to protect Redis / DragonflyDB. Use: SCAN 0 MATCH * COUNT 50")
    }
    val reply = open(config, password) { io -> io.command(*tokens.toTypedArray()) }
    val elapsed = (System.nanoTime() - start) / 1_000_000
    val raw = formatText(reply)
    val (columns, rows) = if (reply is List<*>) tableOf(tokens, reply) else listOf("value") to formatRows(reply)
    return DbQueryResult(
      columns = columns,
      rows = rows.take(MAX_RESULT_ROWS),
      elapsedMs = elapsed,
      rawText = raw,
    )
  }

  private fun <T> open(config: DbConnectionConfig, password: String, block: (RespIo) -> T): T {
    val base = Socket()
    base.connect(InetSocketAddress(config.host, config.port), CONNECT_TIMEOUT_MS)
    base.soTimeout = READ_TIMEOUT_MS
    val socket = try {
      if (config.useTls) {
        base.startTls(config.host, config.port)
      } else {
        base
      }
    } catch (ex: Throwable) {
      runCatching { base.close() }
      throw ex
    }
    socket.use { s ->
      val io = RespIo(BufferedInputStream(s.getInputStream()), BufferedOutputStream(s.getOutputStream()))
      if (password.isNotEmpty()) {
        requireCleartextAllowed("Redis", config.useTls, config.host, s.inetAddress)
        val authRes = if (config.username.isNotBlank()) {
          io.command("AUTH", config.username, password)
        } else {
          io.command("AUTH", password)
        }
        if (authRes is RespError) error(authRes.message)
      }
      val dbIndex = config.database.trim()
      if (dbIndex.isNotEmpty() && dbIndex != "0") {
        val sel = io.command("SELECT", dbIndex)
        if (sel is RespError) error(sel.message)
      }
      return block(io)
    }
  }

  /** Shows the pairs of a hash or a sorted set as two columns. */
  private fun tableOf(tokens: List<String>, reply: List<*>): Pair<List<String>, List<List<String>>> {
    fun pairs(items: List<*>) = items.chunked(2).map { pair -> pair.map { it?.toString() ?: "(nil)" } }
    val scanned = reply.getOrNull(1) as? List<*>
    return when (tokens[0].uppercase()) {
      "SCAN" -> listOf("cursor / key") to formatRows(reply)
      "HGETALL" -> listOf("field", "value") to pairs(reply)
      "HSCAN" -> if (scanned == null || tokens.any { it.equals("NOVALUES", ignoreCase = true) }) listOf("value") to formatRows(reply)
                 else listOf("field", "value") to pairs(scanned)
      "ZSCAN" -> listOf("member", "score") to pairs(scanned.orEmpty())
      "SSCAN" -> listOf("member") to formatRows(scanned.orEmpty())
      "ZRANGE", "ZREVRANGE", "ZRANGEBYSCORE", "ZREVRANGEBYSCORE" ->
        if (tokens.any { it.equals("WITHSCORES", ignoreCase = true) }) listOf("member", "score") to pairs(reply) else listOf("member") to formatRows(reply)
      "XRANGE", "XREVRANGE" -> listOf("id", "fields") to reply.filterIsInstance<List<*>>().map { entry ->
        listOf(entry.getOrNull(0).toString(), pairs(entry.getOrNull(1) as? List<*> ?: emptyList<Any?>()).joinToString(", ") { it.joinToString("=") })
      }
      else -> listOf("value") to formatRows(reply)
    }
  }

  private fun formatRows(reply: Any?): List<List<String>> = when (reply) {
    null -> listOf(listOf("(nil)"))
    is RespError -> error(reply.message)
    is List<*> -> {
      val flat = mutableListOf<List<String>>()
      for (item in reply) {
        if (item is List<*>) {
          item.forEach { flat.add(listOf(it?.toString() ?: "(nil)")) }
        } else {
          flat.add(listOf(item?.toString() ?: "(nil)"))
        }
      }
      flat
    }
    else -> listOf(listOf(reply.toString()))
  }

  private fun formatText(reply: Any?, indent: String = ""): String = when (reply) {
    null -> "${indent}(nil)"
    is RespError -> "${indent}ERROR: ${reply.message}"
    is List<*> -> reply.mapIndexed { idx, item ->
      if (item is List<*>) {
        "${indent}${idx + 1})\n${formatText(item, "$indent  ")}"
      } else {
        "${indent}${idx + 1}) ${item ?: "(nil)"}"
      }
    }.joinToString("\n")
    else -> "$indent$reply"
  }

  private fun quoteArg(arg: String): String =
    if (arg.isEmpty() || arg.any { it.isWhitespace() || it in "\"'\\" }) "\"${arg.replace("\\", "\\\\").replace("\"", "\\\"")}\"" else arg

  private fun tokenize(input: String): List<String> {
    val result = mutableListOf<String>()
    val cur = StringBuilder()
    var i = 0
    var inQuote: Char? = null
    while (i < input.length) {
      val ch = input[i]
      when {
        inQuote != null -> when {
          ch == '\\' && i + 1 < input.length -> {
            cur.append(input[i + 1])
            i += 2
          }
          ch == inQuote -> {
            inQuote = null
            i++
          }
          else -> {
            cur.append(ch)
            i++
          }
        }
        ch == '"' || ch == '\'' -> {
          inQuote = ch
          i++
        }
        ch.isWhitespace() -> {
          if (cur.isNotEmpty()) {
            result.add(cur.toString())
            cur.setLength(0)
          }
          i++
        }
        else -> {
          cur.append(ch)
          i++
        }
      }
    }
    if (cur.isNotEmpty()) result.add(cur.toString())
    return result
  }

  private data class RespError(val message: String)

  private class RespIo(
    private val input: BufferedInputStream,
    private val output: BufferedOutputStream,
  ) {
    fun command(vararg args: String): Any? {
      val sb = StringBuilder()
      sb.append('*').append(args.size).append("\r\n")
      for (arg in args) {
        val bytes = arg.toByteArray(StandardCharsets.UTF_8)
        sb.append('$').append(bytes.size).append("\r\n")
        output.write(sb.toString().toByteArray(StandardCharsets.UTF_8))
        sb.setLength(0)
        output.write(bytes)
        output.write("\r\n".toByteArray(StandardCharsets.UTF_8))
      }
      output.flush()
      return readValue()
    }

    private fun readValue(): Any? {
      val prefix = input.read()
      if (prefix < 0) error("Redis connection closed")
      return when (prefix.toChar()) {
        '+' -> readLine()
        '-' -> RespError(readLine())
        ':' -> readLine().toLongOrNull() ?: 0L
        '$' -> {
          val len = readLine().toInt()
          if (len < 0) null else {
            val buf = input.readNBytes(len)
            if (buf.size < len) error("Truncated bulk string")
            readLine() // CRLF
            String(buf, StandardCharsets.UTF_8)
          }
        }
        '*' -> {
          val count = readLine().toInt()
          if (count < 0) null else (0 until count).map { readValue() }
        }
        else -> error("Unexpected RESP prefix: '${prefix.toChar()}'")
      }
    }

    private fun readLine(): String {
      val buf = StringBuilder()
      while (true) {
        val b = input.read()
        if (b < 0) break
        if (b == '\r'.code) {
          val next = input.read()
          if (next == '\n'.code || next < 0) break
          buf.append('\r').append(next.toChar())
        } else if (b == '\n'.code) {
          break
        } else {
          buf.append(b.toChar())
        }
      }
      return buf.toString()
    }
  }
}
