package dev.cobalt.db.client

import dev.cobalt.db.model.DbClient
import dev.cobalt.db.model.DbColumn
import dev.cobalt.db.model.DbConnectionConfig
import dev.cobalt.db.model.DbItem
import dev.cobalt.db.model.DbKind
import dev.cobalt.db.model.DbQueryResult
import dev.cobalt.db.model.MAX_RESULT_ROWS
import java.sql.Connection
import java.sql.DriverManager

internal class SqliteDbClient : DbClient, SqlEditing {
  override fun listItems(config: DbConnectionConfig, password: String): List<DbItem> {
    val result = execute(
      config,
      password,
      "SELECT name, type FROM sqlite_master WHERE type IN ('table', 'view') ORDER BY name;",
    )
    return result.rows.map { (name, type) -> DbItem(name.orEmpty(), isView = type == "view") }
  }

  override fun listColumns(config: DbConnectionConfig, password: String, item: String): List<DbColumn> =
    execute(config, password, "SELECT name, type FROM pragma_table_info('${item.replace("'", "''")}')").rows.map { (name, type) -> DbColumn(name.orEmpty(), type.orEmpty()) }

  override fun defaultQueryForItem(config: DbConnectionConfig, item: String): String = "SELECT * FROM ${quoteName(DbKind.SQLITE, item)};"

  override fun readTable(config: DbConnectionConfig, password: String, item: String): EditableTable {
    val name = sqlLiteral(item)
    val isTable = execute(config, password, "SELECT type FROM sqlite_master WHERE name = $name AND type IN ('table', 'view')").rows.firstOrNull()?.first() == "table"
    // The hidden columns of a virtual table have the value 1, and `SELECT *` leaves them out.
    val columns = execute(config, password, "SELECT name, type, pk, hidden FROM pragma_table_xinfo($name) WHERE hidden <> 1").rows.map { (column, type, key, hidden) ->
      // A column without a type keeps the type of each value, so a new text would turn a number into a text.
      val hasTextForm = !type.isNullOrBlank() && !type.contains("BLOB", ignoreCase = true)
      EditColumn(column.orEmpty(), isKey = key != "0", isEditable = hidden == "0" && hasTextForm)
    }
    return EditableTable(columns, when {
      !isTable -> "db.table.readonly.view"
      columns.none { it.isKey } || columns.any { it.isKey && !it.isEditable } -> "db.table.readonly.key"
      else -> null
    })
  }

  override fun hasText(column: String, value: String): String = "CAST($column AS TEXT) = ${sqlLiteral(value)} COLLATE BINARY"

  override fun transaction(config: DbConnectionConfig, password: String, block: ((String) -> Int) -> Unit) {
    connect(config).use { connection ->
      connection.autoCommit = false
      connection.createStatement().use { statement ->
        // After an error, the end of the connection rolls the transaction back.
        block { statement.executeUpdate(it) }
      }
      connection.commit()
    }
  }

  private fun connect(config: DbConnectionConfig): Connection {
    Class.forName("org.sqlite.JDBC")
    return DriverManager.getConnection("jdbc:sqlite:${config.filePath}")
  }

  override fun execute(config: DbConnectionConfig, password: String, query: String): DbQueryResult {
    val start = System.nanoTime()
    connect(config).use { conn ->
      conn.createStatement().use { stmt ->
        stmt.maxRows = MAX_RESULT_ROWS
        val hasResultSet = stmt.execute(query)
        val elapsed = (System.nanoTime() - start) / 1_000_000
        if (!hasResultSet) {
          val updated = stmt.updateCount
          return DbQueryResult(
            columns = listOf("status"),
            rows = listOf(listOf("$updated row(s) affected")),
            message = "$updated row(s) affected",
            elapsedMs = elapsed,
          )
        }
        stmt.resultSet.use { rs ->
          val meta = rs.metaData
          val colCount = meta.columnCount
          val columns = (1..colCount).map { meta.getColumnLabel(it) ?: "col_$it" }
          val rows = mutableListOf<List<String?>>()
          while (rs.next() && rows.size < MAX_RESULT_ROWS) {
            rows.add((1..colCount).map { idx -> rs.getString(idx) })
          }
          return DbQueryResult(columns = columns, rows = rows, elapsedMs = elapsed)
        }
      }
    }
  }
}
