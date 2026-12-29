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
)

data class DbQueryResult(
  val columns: List<String>,
  val rows: List<List<String>>,
  val message: String = "",
  val elapsedMs: Long = 0,
  val rawText: String? = null,
)

interface DbClient {
  fun listItems(config: DbConnectionConfig, password: String): List<String>
  fun execute(config: DbConnectionConfig, password: String, query: String): DbQueryResult
  fun defaultQueryForItem(config: DbConnectionConfig, item: String): String
}
