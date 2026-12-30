package dev.cobalt.db.model

const val MAX_RESULT_ROWS = 500
const val CONNECT_TIMEOUT_MS = 10_000
const val READ_TIMEOUT_MS = 30_000

enum class DbKind(
  val displayName: String,
  val defaultPort: Int,
  val defaultDatabase: String,
  val sampleQuery: String,
) {
  SQLITE("SQLite", 0, "", "SELECT name, type FROM sqlite_master WHERE type IN ('table', 'view') ORDER BY name;"),
  POSTGRES("PostgreSQL", 5432, "postgres", "SELECT table_schema, table_name FROM information_schema.tables WHERE table_schema NOT IN ('pg_catalog', 'information_schema') LIMIT 50;"),
  MYSQL("MySQL", 3306, "mysql", "SHOW TABLES;"),
  MONGODB("MongoDB", 27017, "admin", """{ "listCollections": 1 }"""),
  REDIS("Redis / DragonflyDB", 6379, "0", "SCAN 0 MATCH * COUNT 50"),
  CLICKHOUSE("ClickHouse", 8123, "default", "SHOW TABLES"),
  SCYLLA("ScyllaDB / Cassandra", 9042, "", "SELECT keyspace_name, table_name FROM system_schema.tables LIMIT 50;"),
  TYPESENSE("Typesense", 8108, "", "GET /collections"),
  ELASTICSEARCH("Elasticsearch", 9200, "", "GET /_cat/indices?h=index&s=index"),
}

enum class MongoAuthMechanism(val displayName: String) {
  DEFAULT("Default (auto)"),
  SCRAM_SHA_256("SCRAM-SHA-256"),
  SCRAM_SHA_1("SCRAM-SHA-1"),
  NONE("None"),
}

data class DbConnectionConfig(
  var id: String = "",
  var name: String = "",
  var kind: DbKind = DbKind.POSTGRES,
  var host: String = "127.0.0.1",
  var port: Int = 5432,
  var database: String = "postgres",
  var authSource: String = "",
  var authMechanism: MongoAuthMechanism = MongoAuthMechanism.DEFAULT,
  var username: String = "",
  var filePath: String = "",
  var useTls: Boolean = false,
  /** For MongoDB: [host] names a DNS record that gives the servers, as in a `mongodb+srv` address. The client then always uses TLS. */
  var useSrv: Boolean = false,
)

data class DbQueryResult(
  val columns: List<String>,
  /** A `null` cell is a SQL `NULL`. */
  val rows: List<List<String?>>,
  val message: String = "",
  val elapsedMs: Long = 0,
  val rawText: String? = null,
)

/** The first cells of the rows, for a query whose cells are never `NULL`. */
internal fun DbQueryResult.firstColumn(): List<String> = rows.map { it.first().orEmpty() }

/** A table, a view, a collection, a key or an index that the explorer shows. */
data class DbItem(val name: String, val isView: Boolean = false)

data class DbColumn(val name: String, val type: String)

/** The text that a grid shows for a SQL `NULL`. */
const val SQL_NULL: String = "NULL"

interface DbClient {
  /** Returns `null` if the product has no databases, or if one connection cannot open another database. */
  fun listDatabases(config: DbConnectionConfig, password: String): List<String>? = null

  /** The items of the database in [config]. */
  fun listItems(config: DbConnectionConfig, password: String): List<DbItem>

  fun listColumns(config: DbConnectionConfig, password: String, item: String): List<DbColumn> = emptyList()

  fun execute(config: DbConnectionConfig, password: String, query: String): DbQueryResult
  fun defaultQueryForItem(config: DbConnectionConfig, item: String): String

  /** The query that shows [item] when the user opens it. The client can ask the server for the kind of the item. */
  fun openQueryForItem(config: DbConnectionConfig, password: String, item: String): String = defaultQueryForItem(config, item)
}
