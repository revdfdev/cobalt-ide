package dev.cobalt.db.store

import com.intellij.credentialStore.CredentialAttributes
import com.intellij.credentialStore.Credentials
import com.intellij.credentialStore.generateServiceName
import com.intellij.ide.passwordSafe.PasswordSafe
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import dev.cobalt.db.model.DbConnectionConfig
import java.util.UUID

@State(name = "CobaltDbConnections", storages = [Storage("cobalt-db.xml")])
class DbConnectionStore : PersistentStateComponent<DbConnectionStore.State> {
  data class State(var connections: MutableList<DbConnectionConfig> = mutableListOf())

  private val lock = Any()
  private var state = State()

  override fun getState(): State = synchronized(lock) { state }

  override fun loadState(state: State) {
    synchronized(lock) {
      this.state = state
    }
  }

  fun listConnections(): List<DbConnectionConfig> = synchronized(lock) {
    state.connections.map { it.copy() }
  }

  /** The current settings of the connection in [config], with the database of [config]. Returns `null` after the user deletes the connection. */
  fun refresh(config: DbConnectionConfig): DbConnectionConfig? =
    listConnections().firstOrNull { it.id == config.id }?.copy(database = config.database)

  fun saveConnection(config: DbConnectionConfig, password: String?): String {
    val id = config.id.ifBlank { UUID.randomUUID().toString() }
    val copy = config.copy(id = id)
    synchronized(lock) {
      val idx = state.connections.indexOfFirst { it.id == id }
      if (idx >= 0) {
        state.connections[idx] = copy
      } else {
        state.connections.add(copy)
      }
    }
    if (password != null) {
      setPassword(id, copy.username, password)
    }
    return id
  }

  fun deleteConnection(id: String) {
    synchronized(lock) {
      state.connections.removeAll { it.id == id }
    }
    PasswordSafe.instance.set(credentialAttributes(id), null)
  }

  fun getPassword(id: String): String =
    PasswordSafe.instance.getPassword(credentialAttributes(id)).orEmpty()

  private fun setPassword(id: String, username: String, password: String) {
    val attrs = credentialAttributes(id)
    val creds = if (password.isEmpty()) null else Credentials(username.ifBlank { "cobalt" }, password)
    PasswordSafe.instance.set(attrs, creds)
  }

  private fun credentialAttributes(id: String): CredentialAttributes =
    CredentialAttributes(generateServiceName("CobaltDB", id))

  companion object {
    fun getInstance(): DbConnectionStore =
      ApplicationManager.getApplication().getService(DbConnectionStore::class.java)
  }
}
