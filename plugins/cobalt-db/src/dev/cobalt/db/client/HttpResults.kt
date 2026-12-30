package dev.cobalt.db.client

import dev.cobalt.db.model.DbQueryResult
import dev.cobalt.db.model.MAX_RESULT_ROWS

/**
 * Turns the reply of Elasticsearch or Typesense into rows. Each hit of a search, or each object of an array, is one row.
 * A reply that is not JSON, such as the reply of a `_cat` request, has one row for each line. The raw text is always complete.
 */
internal fun httpResult(text: String, elapsedMs: Long): DbQueryResult {
  val reply = if (text.trimStart().firstOrNull() in setOf('{', '[')) runCatching { ExtendedJson.parse(text) }.getOrNull() else null
  val documents = when (reply) {
    null -> return DbQueryResult(listOf("result"), text.lines().filter(String::isNotBlank).take(MAX_RESULT_ROWS).map { listOf(it.trimEnd()) }, elapsedMs = elapsedMs, rawText = text)
    is Map<*, *> -> hitsOf(reply) ?: listOf(reply)
    is List<*> -> reply.map { it as? Map<*, *> ?: mapOf("value" to it) }
    else -> listOf(mapOf("value" to reply))
  }.take(MAX_RESULT_ROWS)
  val columns = documents.flatMapTo(LinkedHashSet()) { document -> document.keys.map { it.toString() } }.toList()
  val rows = documents.map { document -> columns.map { if (it in document) cellText(document[it]) else "" } }
  return DbQueryResult(columns.ifEmpty { listOf("result") }, rows, elapsedMs = elapsedMs, rawText = text)
}

/** Returns `null` if [reply] is not the reply of a search. */
private fun hitsOf(reply: Map<*, *>): List<Map<*, *>>? {
  val hits = reply["hits"]
  // Elasticsearch has a second level, `hits.hits`.
  val items = hits as? List<*> ?: (hits as? Map<*, *>)?.get("hits") as? List<*> ?: return null
  return items.filterIsInstance<Map<*, *>>().map { hit ->
    val source = hit["_source"] as? Map<*, *>
    when {
      source != null -> linkedMapOf<Any?, Any?>("_id" to hit["_id"]) + source
      hit["document"] is Map<*, *> -> hit["document"] as Map<*, *>
      else -> hit
    }
  }
}

private fun cellText(value: Any?): String? = when (value) {
  null -> null
  is String -> value
  else -> ExtendedJson.compact(value)
}
