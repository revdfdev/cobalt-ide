package dev.cobalt.db.client

import dev.cobalt.db.CobaltDbBundle
import dev.cobalt.db.model.DbConnectionConfig
import dev.cobalt.db.model.DbKind

/** A column of a table. A column that is not [isEditable] is computed, or it has bytes that the grid cannot show exactly. */
internal data class EditColumn(val name: String, val isKey: Boolean, val isEditable: Boolean)

/** [problemKey] names the message that says why nobody can edit the table. */
internal data class EditableTable(val columns: List<EditColumn>, val problemKey: String?) {
  /** The table without the columns that a result does not have, for example the hidden columns of MySQL. */
  fun limitTo(shown: List<String>): EditableTable {
    val isKeyHidden = columns.any { it.isKey && it.name !in shown }
    return EditableTable(columns.filter { it.name in shown }, problemKey ?: if (isKeyHidden) "db.table.readonly.key" else null)
  }
}

/** The values are the texts of the grid. `null` is a SQL `NULL`. */
internal sealed interface RowChange {
  /** A column that is missing in [values] gets its default value. */
  data class Insert(val values: Map<String, String?>) : RowChange
  data class Update(val original: Map<String, String?>, val changed: Map<String, String?>) : RowChange
  data class Delete(val original: Map<String, String?>) : RowChange
}

/** Changes the rows of a table. The clients of SQLite, PostgreSQL and MySQL implement it. */
internal interface SqlEditing {
  fun readTable(config: DbConnectionConfig, password: String, item: String): EditableTable

  /** The SQL condition that the text of [column] in a result is exactly [value]. */
  fun hasText(column: String, value: String): String

  /** Runs [block] in one transaction. The function that it gets runs a statement and returns the number of matched rows. */
  fun transaction(config: DbConnectionConfig, password: String, block: ((String) -> Int) -> Unit)
}

/** Saves all [changes] or none of them. A row that is no longer the same on the server stops the save. */
internal fun SqlEditing.submit(config: DbConnectionConfig, password: String, item: String, table: EditableTable, changes: List<RowChange>) {
  val name = quoteItem(config.kind, item)
  val statements = changes.map { change ->
    when (change) {
      is RowChange.Insert -> insertStatement(config.kind, name, change.values) to change
      is RowChange.Update -> {
        val assignments = change.changed.entries.joinToString { (column, value) -> "${quoteName(config.kind, column)} = ${sqlLiteral(value)}" }
        "UPDATE $name SET $assignments WHERE ${sameRow(config.kind, table, change.original)}" to change
      }
      is RowChange.Delete -> "DELETE FROM $name WHERE ${sameRow(config.kind, table, change.original)}" to change
    }
  }
  transaction(config, password) { run ->
    for ((statement, change) in statements) {
      val original = when (change) {
        is RowChange.Insert -> null
        is RowChange.Update -> change.original
        is RowChange.Delete -> change.original
      }
      if (run(statement) != 1 && original != null) {
        val key = table.columns.filter { it.isKey }.joinToString { "${it.name} = ${original[it.name]}" }
        error(CobaltDbBundle.message("db.table.conflict", key))
      }
    }
  }
}

private fun insertStatement(kind: DbKind, name: String, values: Map<String, String?>): String = when {
  values.isNotEmpty() -> "INSERT INTO $name (${values.keys.joinToString { quoteName(kind, it) }}) VALUES (${values.values.joinToString { sqlLiteral(it) }})"
  kind == DbKind.MYSQL -> "INSERT INTO $name () VALUES ()"
  else -> "INSERT INTO $name DEFAULT VALUES"
}

private fun SqlEditing.sameRow(kind: DbKind, table: EditableTable, original: Map<String, String?>): String {
  // The server finds the row by the index of the key. The other conditions detect a change of another person.
  val keys = table.columns.filter { it.isKey }.map { "${quoteName(kind, it.name)} = ${sqlLiteral(original[it.name])}" }
  val values = table.columns.filter { it.isEditable }.map { column ->
    val quoted = quoteName(kind, column.name)
    original[column.name]?.let { hasText(quoted, it) } ?: "$quoted IS NULL"
  }
  return (keys + values).joinToString(" AND ")
}

/** The server converts the text to the type of the column. Each client turns off backslash escapes for its connection. */
internal fun sqlLiteral(value: String?): String {
  if (value == null) return "NULL"
  require('\u0000' !in value) { "A text with a NUL character is not supported" }
  return "'${value.replace("'", "''")}'"
}

internal fun quoteName(kind: DbKind, name: String): String = when (kind) {
  DbKind.MYSQL -> "`${name.replace("`", "``")}`"
  DbKind.CLICKHOUSE -> "`${name.replace("\\", "\\\\").replace("`", "\\`")}`"
  DbKind.SCYLLA -> quoteCql(name)
  else -> "\"${name.replace("\"", "\"\"")}\""
}

/** The name of a table or a view. PostgreSQL items have the schema before a dot. */
internal fun quoteItem(kind: DbKind, item: String): String =
  if (kind == DbKind.POSTGRES) item.split('.').joinToString(".") { quoteName(kind, it) } else quoteName(kind, item)
