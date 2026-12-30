package dev.cobalt.db.client

import dev.cobalt.db.model.DbConnectionConfig
import java.util.HexFormat

private const val MAX_TIME_MS = 25_000
private const val COUNT_TIME_MS = 5_000
private const val SCHEMA_SAMPLE_SIZE = 100
private const val MAX_EXAMPLES = 3

/** The query of the Documents tab. */
internal data class DocumentQuery(
  val filter: Map<String, Any?>,
  val projection: Map<String, Any?>,
  val sort: Map<String, Any?>,
  val page: Int,
  val pageSize: Int,
)

/** [total] is `null` if the server could not count the documents in time. */
internal data class DocumentPage(val documents: List<Map<String, Any?>>, val total: Long?)

internal data class FieldSummary(val path: String, val types: Map<String, Int>, val present: Int, val sampleSize: Int, val examples: List<String>)

internal data class IndexSummary(val name: String, val keys: String, val properties: String)

/** The operations on one collection. Each call opens one connection. */
internal class MongoCollection(private val config: DbConnectionConfig, private val password: String, private val name: String) {
  private val client = MongoWireClient()

  fun find(query: DocumentQuery): DocumentPage = session { session ->
    val command = linkedMapOf<String, Any?>("find" to name, "filter" to query.filter)
    if (query.projection.isNotEmpty()) command["projection"] = query.projection
    if (query.sort.isNotEmpty()) command["sort"] = query.sort
    command["skip"] = query.page * query.pageSize
    command["limit"] = query.pageSize
    command["maxTimeMS"] = MAX_TIME_MS
    val documents = session.documents(command, query.pageSize)
    val total = try {
      (session.command(linkedMapOf("count" to name, "query" to query.filter, "maxTimeMS" to COUNT_TIME_MS))["n"] as Number).toLong()
    }
    catch (_: IllegalStateException) {
      null
    }
    DocumentPage(documents, total)
  }

  fun aggregate(pipeline: List<*>, limit: Int): List<Map<String, Any?>> = session { session ->
    session.documents(
      linkedMapOf("aggregate" to name, "pipeline" to pipeline, "cursor" to emptyMap<String, Any?>(), "maxTimeMS" to MAX_TIME_MS),
      limit,
    )
  }

  fun insert(documents: List<Map<String, Any?>>) {
    session { it.command(linkedMapOf("insert" to name, "documents" to documents)) }
  }

  /**
   * Writes only the fields that differ between [original] and [edited]. The update applies only while these fields still have the values
   * of [original], so it does not overwrite the change of another person. Returns `false` if the document changed or no longer exists.
   */
  fun update(original: Map<String, Any?>, edited: Map<String, Any?>): Boolean {
    require(original["_id"] == edited["_id"]) { "The _id of a document cannot change" }
    val changed = (original.keys + edited.keys).filter { (it in original) != (it in edited) || original[it] != edited[it] }
    if (changed.isEmpty()) return true
    val unsupported = changed.firstOrNull { '.' in it || it.startsWith('$') }
    require(unsupported == null) { "The field \"$unsupported\" has a special name. Change it in the shell" }

    val filter = linkedMapOf<String, Any?>("_id" to mapOf("\$eq" to original["_id"]))
    for (key in changed) filter[key] = if (key in original) mapOf("\$eq" to original[key]) else mapOf("\$exists" to false)
    val change = LinkedHashMap<String, Any?>()
    val set = changed.filter { it in edited }.associateWith { edited[it] }
    val unset = changed.filter { it !in edited }.associateWith { "" }
    if (set.isNotEmpty()) change["\$set"] = set
    if (unset.isNotEmpty()) change["\$unset"] = unset
    val reply = session { it.command(linkedMapOf("update" to name, "updates" to listOf(linkedMapOf("q" to filter, "u" to change)))) }
    return (reply["n"] as Number).toInt() == 1
  }

  fun delete(id: Any?): Boolean {
    val filter = mapOf("_id" to mapOf("\$eq" to id))
    val reply = session { it.command(linkedMapOf("delete" to name, "deletes" to listOf(linkedMapOf("q" to filter, "limit" to 1)))) }
    return (reply["n"] as Number).toInt() == 1
  }

  fun indexes(): List<IndexSummary> = session { session ->
    session.documents(mapOf("listIndexes" to name), Int.MAX_VALUE).map { index ->
      val properties = index.filterKeys { it !in setOf("v", "key", "name", "ns") }
      IndexSummary(index["name"].toString(), ExtendedJson.compact(index["key"]), if (properties.isEmpty()) "" else ExtendedJson.compact(properties))
    }
  }

  /** Describes the fields of a random sample. A field of a nested document has a path such as `address.city`. */
  fun schema(): List<FieldSummary> {
    val documents = aggregate(listOf(mapOf("\$sample" to mapOf("size" to SCHEMA_SAMPLE_SIZE))), SCHEMA_SAMPLE_SIZE)
    val valuesByPath = LinkedHashMap<String, MutableList<Any?>>()
    fun collect(prefix: String, document: Map<*, *>) {
      for ((key, value) in document) {
        val path = prefix + key
        valuesByPath.getOrPut(path) { ArrayList() }.add(value)
        if (value is Map<*, *> && bsonTypeName(value) == "Object") collect("$path.", value)
      }
    }
    documents.forEach { collect("", it) }
    return valuesByPath.map { (path, values) ->
      val types = values.groupingBy(::bsonTypeName).eachCount().entries.sortedByDescending { it.value }.associate { it.toPair() }
      val examples = values.filter { it !is List<*> && it != null && bsonTypeName(it) != "Object" }.map(::displayText).distinct().take(MAX_EXAMPLES)
      FieldSummary(path, types, values.size, documents.size, examples)
    }
  }

  private fun <T> session(block: (MongoSession) -> T): T = client.session(config, password, block)
}

internal fun bsonTypeName(value: Any?): String = when (value) {
  null -> "Null"
  is Boolean -> "Boolean"
  is Int -> "Int32"
  is Long -> "Int64"
  is Double -> "Double"
  is String -> "String"
  is List<*> -> "Array"
  is Map<*, *> -> when (value.keys.firstOrNull()) {
    Bson.OBJECT_ID -> "ObjectId"
    Bson.DATE -> "Date"
    Bson.DECIMAL -> "Decimal128"
    Bson.BINARY -> if ((value[Bson.BINARY] as? Map<*, *>)?.get("subType") == "04") "UUID" else "Binary"
    Bson.REGEX -> "RegExp"
    Bson.TIMESTAMP -> "Timestamp"
    Bson.MIN_KEY -> "MinKey"
    Bson.MAX_KEY -> "MaxKey"
    Bson.UNDEFINED -> "Undefined"
    Bson.SYMBOL -> "Symbol"
    Bson.CODE -> "Code"
    Bson.DB_POINTER -> "DBPointer"
    else -> "Object"
  }
  else -> "Unknown"
}

/** A short text for the reader, with the type names of the Mongo shell. */
internal fun displayText(value: Any?): String {
  val content = (value as? Map<*, *>)?.values?.firstOrNull()
  return when (val type = bsonTypeName(value)) {
    "Array" -> "Array (${(value as List<*>).size})"
    "Object" -> "Object"
    "ObjectId" -> "ObjectId('$content')"
    "Date", "Decimal128" -> content.toString()
    "MinKey", "MaxKey" -> type
    "UUID" -> "UUID('${uuidText(Bson.binaryBytes(value))}')"
    else -> ExtendedJson.compact(value)
  }
}

private fun uuidText(bytes: ByteArray?): String {
  val hex = HexFormat.of().formatHex(bytes ?: ByteArray(0))
  if (hex.length != 32) return hex
  return listOf(0 to 8, 8 to 12, 12 to 16, 16 to 20, 20 to 32).joinToString("-") { (from, to) -> hex.substring(from, to) }
}
