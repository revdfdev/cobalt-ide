package dev.cobalt.db.query

import dev.cobalt.db.client.parseHttpQuery
import dev.cobalt.db.model.DbKind

/**
 * Query text for one page of a result.
 * When [pageable] is false, [text] is the unchanged query of the user, and a second run can repeat its side effects.
 */
internal data class PagedQuery(val text: String, val pageable: Boolean)

internal object QueryRules {
  private val SQL_PAGING_BLOCKERS = setOf("LIMIT", "OFFSET", "FETCH", "FOR", "INTO", "FORMAT", "SETTINGS", "PROCEDURE", "LOCK")
  private val MONGO_PAGING_KEYS = setOf("limit", "skip", "batchSize", "singleBatch")
  private val TRANSACTION_CLOSERS = setOf("COMMIT", "ROLLBACK", "END", "ABORT")
  private val REDIS_TRANSACTION_COMMANDS = setOf("MULTI", "EXEC", "DISCARD", "WATCH", "UNWATCH")
  private val WORD = Regex("[A-Za-z_][A-Za-z_0-9]*")

  /** Adds paging only to a read query that has no paging of its own. */
  fun paginate(kind: DbKind, query: String, limit: Int, offset: Int): PagedQuery {
    val paged = when (kind) {
      DbKind.SQLITE, DbKind.POSTGRES, DbKind.MYSQL, DbKind.CLICKHOUSE -> paginateSql(kind, query, limit, offset)
      DbKind.MONGODB -> paginateMongo(query, limit, offset)
      DbKind.ELASTICSEARCH -> paginateElasticsearch(query, limit, offset)
      DbKind.TYPESENSE -> paginateTypesense(query, limit, offset)
      DbKind.REDIS, DbKind.SCYLLA -> null
    }
    return if (paged == null) PagedQuery(query, pageable = false) else PagedQuery(paged, pageable = true)
  }

  /**
   * Each run uses its own connection, so a transaction that does not start and end in the same run has no effect.
   */
  fun hasUnsupportedTransaction(kind: DbKind, query: String): Boolean = when (kind) {
    DbKind.REDIS -> WORD.find(query)?.value?.uppercase() in REDIS_TRANSACTION_COMMANDS
    DbKind.SQLITE, DbKind.MYSQL, DbKind.CLICKHOUSE -> transactionWords(kind, query).isNotEmpty()
    DbKind.POSTGRES -> {
      var open = false
      var unsupported = false
      for (word in transactionWords(kind, query)) {
        when (word) {
          "BEGIN", "START" -> open = true
          in TRANSACTION_CLOSERS -> if (open) open = false else unsupported = true
          else -> if (!open) unsupported = true
        }
      }
      open || unsupported
    }
    DbKind.MONGODB, DbKind.SCYLLA, DbKind.TYPESENSE, DbKind.ELASTICSEARCH -> false
  }

  /** The words of the statements that control a transaction, in the order of the query. */
  private fun transactionWords(kind: DbKind, query: String): List<String> {
    val statements = maskSql(kind, query).split(';').map { statement -> WORD.findAll(statement).take(2).map { it.value.uppercase() }.toList() }
      .filter { it.isNotEmpty() }
    // The body of a trigger or a routine contains BEGIN and END, which do not control a transaction.
    if (statements.firstOrNull()?.first() == "CREATE") return emptyList()
    return statements.mapNotNull { words ->
      val first = words[0]
      when {
        first == "BEGIN" || first == "SAVEPOINT" || first == "RELEASE" || first in TRANSACTION_CLOSERS -> first
        first == "START" && words.getOrNull(1) == "TRANSACTION" -> first
        first == "SET" && words.getOrNull(1) == "AUTOCOMMIT" -> first
        else -> null
      }
    }
  }

  private fun paginateSql(kind: DbKind, query: String, limit: Int, offset: Int): String? {
    val statement = query.trim().trimEnd(';', ' ', '\t', '\r', '\n')
    val masked = maskSql(kind, statement)
    if (';' in masked) return null
    val words = WORD.findAll(masked).map { it.value.uppercase() }.toList()
    if (words.firstOrNull() != "SELECT" || words.any { it in SQL_PAGING_BLOCKERS }) return null
    // The clause starts on a new line, so a line comment at the end of the query does not hide it.
    return "$statement\nLIMIT $limit OFFSET $offset"
  }

  private fun paginateMongo(query: String, limit: Int, offset: Int): String? {
    val command = query.trim()
    val keys = topLevelKeys(command) ?: return null
    if (keys.firstOrNull() != "find" || keys.any { it in MONGO_PAGING_KEYS }) return null
    return command.dropLast(1).trimEnd() + ", \"skip\": $offset, \"limit\": $limit, \"batchSize\": $limit }"
  }

  private fun paginateElasticsearch(query: String, limit: Int, offset: Int): String? {
    val (method, path, body) = parseHttpQuery(query)
    if (method != "GET" && method != "POST") return null
    if (path.substringBefore('?').trimEnd('/').substringAfterLast('/') != "_search") return null
    val parameters = parameterNames(path)
    if ("from" in parameters || "size" in parameters || "scroll" in parameters) return null
    if (body.isNotEmpty()) {
      val keys = topLevelKeys(body) ?: return null
      if ("from" in keys || "size" in keys || "search_after" in keys) return null
    }
    return "$method ${appendParameters(path, "from=$offset&size=$limit")}" + if (body.isEmpty()) "" else "\n$body"
  }

  private fun paginateTypesense(query: String, limit: Int, offset: Int): String? {
    val (method, path, body) = parseHttpQuery(query)
    if (method != "GET" || body.isNotEmpty() || !path.substringBefore('?').endsWith("/documents/search")) return null
    val parameters = parameterNames(path)
    if (parameters.any { it == "page" || it == "per_page" || it == "offset" || it == "limit" }) return null
    return "GET ${appendParameters(path, "page=${offset / limit + 1}&per_page=$limit")}"
  }

  private fun parameterNames(path: String): Set<String> =
    path.substringAfter('?', "").split('&').mapTo(HashSet()) { it.substringBefore('=') }

  private fun appendParameters(path: String, parameters: String): String = path + (if ('?' in path) "&" else "?") + parameters

  /** The keys of the outer JSON object, or `null` when [json] is not exactly one object. */
  private fun topLevelKeys(json: String): List<String>? {
    val text = json.trim()
    if (!text.startsWith('{')) return null
    val keys = mutableListOf<String>()
    var depth = 0
    var i = 0
    while (i < text.length) {
      when (text[i]) {
        '{', '[' -> depth++
        '}', ']' -> {
          depth--
          if (depth == 0) return if (i == text.lastIndex) keys else null
        }
        '"' -> {
          val start = i + 1
          i = start
          while (i < text.length && text[i] != '"') i += if (text[i] == '\\') 2 else 1
          if (i >= text.length) return null
          var next = i + 1
          while (next < text.length && text[next].isWhitespace()) next++
          if (depth == 1 && next < text.length && text[next] == ':') keys.add(text.substring(start, i))
        }
      }
      i++
    }
    return null
  }

  /** Replaces the comments, the string literals and the quoted names with spaces. */
  private fun maskSql(kind: DbKind, sql: String): String {
    val out = StringBuilder(sql)
    val backslashEscapes = kind == DbKind.MYSQL || kind == DbKind.CLICKHOUSE
    var i = 0
    while (i < sql.length) {
      val end = when {
        sql.startsWith("--", i) || (kind == DbKind.MYSQL && sql[i] == '#') -> sql.indexOf('\n', i).orEnd(sql)
        sql.startsWith("/*", i) -> (sql.indexOf("*/", i + 2).takeIf { it >= 0 }?.plus(2)) ?: sql.length
        sql[i] == '\'' || sql[i] == '"' || sql[i] == '`' -> endOfQuoted(sql, i, backslashEscapes)
        kind == DbKind.POSTGRES && sql[i] == '$' -> endOfDollarQuoted(sql, i)
        else -> i
      }
      if (end == i) {
        i++
      }
      else {
        for (index in i until end) out.setCharAt(index, ' ')
        i = end
      }
    }
    return out.toString()
  }

  private fun endOfQuoted(sql: String, start: Int, backslashEscapes: Boolean): Int {
    val quote = sql[start]
    var i = start + 1
    while (i < sql.length) {
      when {
        backslashEscapes && sql[i] == '\\' -> i += 2
        sql[i] != quote -> i++
        i + 1 < sql.length && sql[i + 1] == quote -> i += 2
        else -> return i + 1
      }
    }
    return sql.length
  }

  private fun endOfDollarQuoted(sql: String, start: Int): Int {
    val tag = DOLLAR_TAG.matchAt(sql, start)?.value ?: return start
    return sql.indexOf(tag, start + tag.length).takeIf { it >= 0 }?.plus(tag.length) ?: sql.length
  }

  private fun Int.orEnd(text: String): Int = if (this < 0) text.length else this

  private val DOLLAR_TAG = Regex("""\$(?:[A-Za-z_][A-Za-z_0-9]*)?\$""")
}
