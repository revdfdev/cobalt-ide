package dev.cobalt.ai.account

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.SerializablePersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.util.messages.Topic
import com.intellij.util.xmlb.annotations.Attribute
import dev.cobalt.ai.CobaltAiBundle
import java.nio.file.Files
import java.nio.file.Path

private const val MAX_FOLDER_NAME_LENGTH = 40

enum class AiProvider(private val nameKey: String) {
  CLAUDE("account.provider.claude"),
  ANTIGRAVITY("account.provider.antigravity");

  val displayName: String
    get() = CobaltAiBundle.message(nameKey)
}

/** An account that the user added. `null` stands for the login that the tool uses without Cobalt. */
data class AiAccount(val id: String, val provider: AiProvider, val name: String) {
  internal val folder: Path
    get() = accountsFolder().resolve(id)
}

/** The accounts that the user added in Cobalt. All windows share this list. */
@Service(Service.Level.APP)
@State(name = "CobaltAiAccounts", storages = [Storage("cobalt-ai-accounts.xml", roamingType = RoamingType.DISABLED)])
internal class AiAccounts : SerializablePersistentStateComponent<AiAccounts.AccountList>(AccountList()) {
  data class AccountList(@JvmField val accounts: List<StoredAccount> = emptyList())

  data class StoredAccount(
    @JvmField @Attribute val id: String = "",
    @JvmField @Attribute val provider: String = "",
    @JvmField @Attribute val name: String = "",
  )

  fun all(provider: AiProvider): List<AiAccount> =
    state.accounts.filter { it.provider == provider.name && it.id.isNotEmpty() }.map { AiAccount(it.id, provider, it.name) }

  fun find(provider: AiProvider, id: String): AiAccount? = all(provider).find { it.id == id }

  fun add(provider: AiProvider, name: String): AiAccount {
    val base = "${provider.name.lowercase()}-${folderName(name)}"
    val usedIds = state.accounts.mapTo(HashSet()) { it.id }
    val id = generateSequence(1) { it + 1 }
      .map { if (it == 1) base else "$base-$it" }
      .first { it !in usedIds && Files.notExists(accountsFolder().resolve(it)) }
    updateState { AccountList(it.accounts + StoredAccount(id, provider.name, name)) }
    return AiAccount(id, provider, name)
  }

  /** The windows that use [account] go back to the default login. */
  fun remove(account: AiAccount) {
    for (project in ProjectManager.getInstance().openProjects) {
      val windowAccounts = WindowAccounts.getInstance(project)
      if (windowAccounts.account(account.provider) == account) windowAccounts.use(account.provider, null)
    }
    updateState { list -> AccountList(list.accounts.filter { it.id != account.id }) }
  }

  private fun folderName(name: String): String =
    name.lowercase().replace(Regex("[^a-z0-9]+"), "-").take(MAX_FOLDER_NAME_LENGTH).trim('-').ifEmpty { "account" }

  companion object {
    fun getInstance(): AiAccounts = service()
  }
}

/** The AI accounts that the window of one project uses. The project remembers them on this computer only. */
@Service(Service.Level.PROJECT)
@State(name = "CobaltAiWindowAccounts", storages = [Storage(StoragePathMacros.WORKSPACE_FILE)])
class WindowAccounts(private val project: Project) : SerializablePersistentStateComponent<WindowAccounts.Choice>(Choice()) {
  data class Choice(
    @JvmField @Attribute val claude: String = "",
    @JvmField @Attribute val antigravity: String = "",
    @JvmField @Attribute val isMade: Boolean = false,
  )

  /** Returns `null` for the default login. */
  fun account(provider: AiProvider): AiAccount? {
    val id = accountId(provider)
    return if (id.isEmpty()) null else AiAccounts.getInstance().find(provider, id)
  }

  fun displayName(provider: AiProvider): String = account(provider)?.name ?: CobaltAiBundle.message("account.default")

  /** `false` until the user chooses, and after the user removed an account that this window used. */
  internal val isChoiceMade: Boolean
    get() = state.isMade && AiProvider.entries.none { accountId(it).isNotEmpty() && account(it) == null }

  internal fun keepAccounts() {
    updateState { it.copy(isMade = true) }
  }

  internal fun use(provider: AiProvider, account: AiAccount?) {
    val previous = account(provider)
    updateState {
      val id = account?.id.orEmpty()
      when (provider) {
        AiProvider.CLAUDE -> it.copy(claude = id, isMade = true)
        AiProvider.ANTIGRAVITY -> it.copy(antigravity = id, isMade = true)
      }
    }
    ApplicationManager.getApplication().messageBus.syncPublisher(WindowAccountListener.TOPIC)
      .accountChosen(project, provider, isDifferent = previous != account)
  }

  private fun accountId(provider: AiProvider): String = when (provider) {
    AiProvider.CLAUDE -> state.claude
    AiProvider.ANTIGRAVITY -> state.antigravity
  }

  companion object {
    fun getInstance(project: Project): WindowAccounts = project.service()
  }
}

fun interface WindowAccountListener {
  /** The user chose the account of [provider] for the window of [project]. [isDifferent] is `false` when the window already used it. */
  fun accountChosen(project: Project, provider: AiProvider, isDifferent: Boolean)

  companion object {
    @Topic.AppLevel
    @JvmField
    val TOPIC: Topic<WindowAccountListener> = Topic(WindowAccountListener::class.java, Topic.BroadcastDirection.NONE)
  }
}
