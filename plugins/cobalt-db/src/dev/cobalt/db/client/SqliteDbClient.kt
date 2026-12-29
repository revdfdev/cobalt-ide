package dev.cobalt.db.client

import dev.cobalt.db.model.DbClient
import dev.cobalt.db.model.DbConnectionConfig
import dev.cobalt.db.model.DbQueryResult
import dev.cobalt.db.model.MAX_RESULT_ROWS
import java.sql.DriverManager

class SqliteDbClient : DbClient {
  override fun listItems(config: DbConnectionConfig, password: String): List<String> {
    val result = execute(
      config,
      password,
      "SELECT name FROM sqlite_master WHERE type IN ('table', 'view') ORDER BY name;",
    )
    return result.rows.mapNotNull { it.firstOrNull() }
  }

  override fun defaultQueryForItem(config: DbConnectionConfig, item: String): String {
    val escaped = item.replace("\"", "\"\"")
    return "SELECT * FROM \"$escaped\" LIMIT 100;"
  }

  override fun execute(config: DbConnectionConfig, password: String, query: String): DbQueryResult {
    val start = System.nanoTime()
    Class.forName("org.sqlite.JDBC")
    val url = "jdbc:sqlite:${config.filePath}"
    DriverManager.getConnection(url).use { conn ->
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
          val rows = mutableListOf<List<String>>()
          while (rs.next() && rows.size < MAX_RESULT_ROWS) {
            rows.add((1..colCount).map { idx -> rs.getString(idx) ?: "NULL" })
          }
          return DbQueryResult(columns = columns, rows = rows, elapsedMs = elapsed)
        }
      }
    }
  }
}
