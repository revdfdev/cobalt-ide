package dev.cobalt.db.store

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage

private const val MAX_HISTORY_PER_CONNECTION = 50

/** The history is a plain text file, so a statement that can contain a password must stay out of it. */
private val SECRET_PATTERN = Regex(
  """\bpassword\b|\bidentified\s+(by|with)\b|\brequirepass\b|\bmasterauth\b|\bsetuser\b|"pwd"|^\s*auth\s|^\s*hello\s.*\sauth\s""",
  RegexOption.IGNORE_CASE,
)

data class SavedQuery(
  var name: String = "",
  var query: String = "",
)

data class ConnectionQueries(
  var history: MutableList<String> = mutableListOf(),
  var saved: MutableList<SavedQuery> = mutableListOf(),
)

@State(name = "CobaltDbQueries", storages = [Storage("cobalt-db-queries.xml")])
class DbQueryStore : PersistentStateComponent<DbQueryStore.State> {
  data class State(var byConnection: MutableMap<String, ConnectionQueries> = linkedMapOf())

  private val lock = Any()
  private var state = State()

  override fun getState(): State = synchronized(lock) { state }

  override fun loadState(state: State) {
    synchronized(lock) {
      this.state = state
      state.byConnection.values.forEach { bucket -> bucket.history.removeAll(SECRET_PATTERN::containsMatchIn) }
    }
  }

  fun recordHistory(connectionId: String, query: String) {
    val trimmed = query.trim()
    if (connectionId.isBlank() || trimmed.isEmpty() || SECRET_PATTERN.containsMatchIn(trimmed)) return
    synchronized(lock) {
      val bucket = state.byConnection.getOrPut(connectionId) { ConnectionQueries() }
      bucket.history.remove(trimmed)
      bucket.history.add(0, trimmed)
      while (bucket.history.size > MAX_HISTORY_PER_CONNECTION) {
        bucket.history.removeAt(bucket.history.lastIndex)
      }
    }
  }

  fun getHistory(connectionId: String): List<String> = synchronized(lock) {
    state.byConnection[connectionId]?.history?.toList().orEmpty()
  }

  fun clearHistory(connectionId: String) {
    synchronized(lock) {
      state.byConnection[connectionId]?.history?.clear()
    }
  }

  fun saveQuery(connectionId: String, name: String, query: String) {
    val trimmedName = name.trim()
    val trimmedQuery = query.trim()
    if (connectionId.isBlank() || trimmedName.isEmpty() || trimmedQuery.isEmpty()) return
    synchronized(lock) {
      val bucket = state.byConnection.getOrPut(connectionId) { ConnectionQueries() }
      val existing = bucket.saved.indexOfFirst { it.name.equals(trimmedName, ignoreCase = true) }
      val entry = SavedQuery(trimmedName, trimmedQuery)
      if (existing >= 0) bucket.saved[existing] = entry else bucket.saved.add(entry)
    }
  }

  fun deleteSavedQuery(connectionId: String, name: String) {
    synchronized(lock) {
      state.byConnection[connectionId]?.saved?.removeAll { it.name.equals(name, ignoreCase = true) }
    }
  }

  fun getSavedQueries(connectionId: String): List<SavedQuery> = synchronized(lock) {
    state.byConnection[connectionId]?.saved?.map { it.copy() }.orEmpty()
  }

  companion object {
    fun getInstance(): DbQueryStore =
      ApplicationManager.getApplication().getService(DbQueryStore::class.java)
  }
}
