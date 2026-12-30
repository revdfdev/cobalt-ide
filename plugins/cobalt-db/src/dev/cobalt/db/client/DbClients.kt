package dev.cobalt.db.client

import dev.cobalt.db.model.DbClient
import dev.cobalt.db.model.DbKind

internal fun clientFor(kind: DbKind): DbClient = when (kind) {
  DbKind.SQLITE -> SqliteDbClient()
  DbKind.POSTGRES -> PostgresWireClient()
  DbKind.MYSQL -> MysqlWireClient()
  DbKind.MONGODB -> MongoWireClient()
  DbKind.REDIS -> RedisRespClient()
  DbKind.CLICKHOUSE -> ClickHouseHttpClient()
  DbKind.SCYLLA -> ScyllaCqlClient()
  DbKind.TYPESENSE -> TypesenseHttpClient()
  DbKind.ELASTICSEARCH -> ElasticsearchHttpClient()
}
