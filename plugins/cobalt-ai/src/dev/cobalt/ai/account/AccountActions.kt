package dev.cobalt.ai.account

import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.actionSystem.KeepPopupOnPerform
import com.intellij.openapi.actionSystem.ex.ActionUtil
import com.intellij.openapi.actionSystem.impl.SimpleDataContext
import com.intellij.openapi.application.EDT
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.DumbAwareToggleAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.InputValidatorEx
import com.intellij.openapi.ui.MessageDialogBuilder
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.ui.popup.ListPopup
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.util.io.NioFiles
import com.intellij.openapi.util.text.StringUtil
import dev.cobalt.ai.CobaltAiBundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.plugins.terminal.TerminalToolWindowManager
import java.io.IOException
import kotlin.time.Duration.Companion.seconds

private val LOG = logger<AccountManager>()

internal const val NOTIFICATION_GROUP = "Cobalt AI"
private const val CLAUDE_PATH_PROPERTY = "cobalt.ai.claude.path"

/** Longer than the time after which the OSS AI Host ends an extension that does not stop. */
private val EXTENSION_STOP_TIME = 10.seconds

/** The menu that shows the accounts of the window and lets the user change them. */
internal fun createAccountPopup(project: Project): ListPopup {
  val group = DefaultActionGroup()
  for (provider in AiProvider.entries) {
    group.addSeparator(provider.displayName)
    group.add(UseAccountAction(project, provider, null))
    val accounts = AiAccounts.getInstance().all(provider)
    accounts.forEach { group.add(UseAccountAction(project, provider, it)) }
    group.add(action(CobaltAiBundle.message("account.action.add", provider.displayName)) { AccountManager.getInstance(project).add(provider) })
    if (provider == AiProvider.CLAUDE) {
      WindowAccounts.getInstance(project).account(provider)?.let { account ->
        group.add(action(CobaltAiBundle.message("account.action.sign.in", account.name)) { AccountManager.getInstance(project).signInToClaude(account) })
      }
    }
    if (accounts.isNotEmpty()) {
      val removeGroup = DefaultActionGroup.createPopupGroup { CobaltAiBundle.message("account.action.remove") }
      accounts.forEach { account ->
        removeGroup.add(action(CobaltAiBundle.message("account.action.remove.one", account.name)) { AccountManager.getInstance(project).remove(account) })
      }
      group.add(removeGroup)
    }
  }
  val dataContext = SimpleDataContext.getProjectContext(project)
  return JBPopupFactory.getInstance()
    .createActionGroupPopup(CobaltAiBundle.message("account.popup.title"), group, dataContext, JBPopupFactory.ActionSelectionAid.SPEEDSEARCH, true)
}

private fun action(text: String, perform: () -> Unit) = object : DumbAwareAction() {
  init {
    // The name of an account can have an underscore. It is not a mnemonic.
    templatePresentation.setText(text, false)
  }

  override fun actionPerformed(e: AnActionEvent) = perform()
}

private class UseAccountAction(
  private val project: Project,
  private val provider: AiProvider,
  private val account: AiAccount?,
) : DumbAwareToggleAction() {
  init {
    templatePresentation.setText(account?.name ?: CobaltAiBundle.message("account.default"), false)
    templatePresentation.keepPopupOnPerform = KeepPopupOnPerform.Never
  }

  override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

  override fun update(e: AnActionEvent) {
    super.update(e)
    e.presentation.putClientProperty(ActionUtil.SECONDARY_TEXT, loginText())
  }

  private fun loginText(): String? = when (provider) {
    AiProvider.CLAUDE -> claudeEmail(account) ?: CobaltAiBundle.message("account.signed.out")
    AiProvider.ANTIGRAVITY -> when {
      // The password store of the computer has this login, and a read of it can ask the user for a password.
      account == null -> null
      isSignedInToAntigravity(account) -> CobaltAiBundle.message("account.signed.in")
      else -> CobaltAiBundle.message("account.signed.out")
    }
  }

  override fun isSelected(e: AnActionEvent): Boolean = WindowAccounts.getInstance(project).account(provider) == account

  override fun setSelected(e: AnActionEvent, state: Boolean) = WindowAccounts.getInstance(project).use(provider, account)
}

@Service(Service.Level.PROJECT)
internal class AccountManager(private val project: Project, private val coroutineScope: CoroutineScope) {
  fun add(provider: AiProvider) {
    val name = Messages.showInputDialog(
      project,
      CobaltAiBundle.message(if (provider == AiProvider.CLAUDE) "account.add.message.claude" else "account.add.message.antigravity"),
      CobaltAiBundle.message("account.add.title", provider.displayName),
      null,
      null,
      AccountNameValidator(provider),
    )?.trim() ?: return
    val account = AiAccounts.getInstance().add(provider, name)
    coroutineScope.launch {
      val hasLinks = try {
        withContext(Dispatchers.IO) { account.prepareFolder() }
      }
      catch (e: IOException) {
        LOG.warn(e)
        withContext(Dispatchers.EDT) {
          AiAccounts.getInstance().remove(account)
          notifyError(CobaltAiBundle.message("account.add.failed", name, e.message ?: e.javaClass.simpleName))
        }
        return@launch
      }
      withContext(Dispatchers.EDT) {
        WindowAccounts.getInstance(project).use(provider, account)
        if (!hasLinks) {
          val messageKey = if (provider == AiProvider.CLAUDE) "account.add.no.links.claude" else "account.add.no.links.antigravity"
          notify(CobaltAiBundle.message(messageKey, name), NotificationType.WARNING)
        }
        // The Antigravity extension has its own sign-in page.
        if (provider == AiProvider.CLAUDE) signInToClaude(account)
      }
    }
  }

  /** The window must use [account], because a new terminal gets the account from [AccountTerminalCustomizer]. */
  fun signInToClaude(account: AiAccount) {
    coroutineScope.launch {
      val binary = withContext(Dispatchers.IO) { findClaude() }
      withContext(Dispatchers.EDT) {
        if (binary == null) {
          notifyError(CobaltAiBundle.message("account.claude.missing", CLAUDE_PATH_PROPERTY))
          return@withContext
        }
        TerminalToolWindowManager.getInstance(project)
          .createShellWidget(project.basePath, CobaltAiBundle.message("account.sign.in.tab", account.name), true, false)
          .sendCommandToExecute("${quoteForShell(binary)} auth login")
      }
    }
  }

  private fun findClaude(): String? =
    System.getProperty(CLAUDE_PATH_PROPERTY)?.takeIf { it.isNotBlank() } ?: PathEnvironmentVariableUtil.findFirst("claude")?.toString()

  private fun quoteForShell(path: String): String = when {
    path.none { it.isWhitespace() || it == '\'' } -> path
    SystemInfo.isWindows -> "\"$path\""
    else -> "'${path.replace("'", "'\"'\"'")}'"
  }

  fun remove(account: AiAccount) {
    val messageKey = if (account.provider == AiProvider.CLAUDE) "account.remove.message.claude" else "account.remove.message.antigravity"
    val isConfirmed = MessageDialogBuilder
      .yesNo(CobaltAiBundle.message("account.remove.title", account.name), CobaltAiBundle.message(messageKey))
      .yesText(CobaltAiBundle.message("account.remove.button"))
      .noText(Messages.getCancelButton())
      .asWarning()
      .ask(project)
    if (!isConfirmed) return
    AiAccounts.getInstance().remove(account)
    coroutineScope.launch(Dispatchers.IO) {
      try {
        // This deletes the links to the shared files, not the files.
        NioFiles.deleteRecursively(account.folder)
        // An extension that stops can still write to the folder.
        delay(EXTENSION_STOP_TIME)
        val isAddedAgain = AiAccounts.getInstance().find(account.provider, account.id) != null
        if (!isAddedAgain) NioFiles.deleteRecursively(account.folder)
      }
      catch (e: IOException) {
        LOG.warn(e)
        withContext(Dispatchers.EDT) { notifyError(CobaltAiBundle.message("account.remove.failed", account.folder.toString())) }
      }
    }
  }

  private fun notifyError(text: String) = notify(text, NotificationType.ERROR)

  private fun notify(text: String, type: NotificationType) {
    NotificationGroupManager.getInstance().getNotificationGroup(NOTIFICATION_GROUP)
      .createNotification(StringUtil.escapeXmlEntities(text), type)
      .notify(project)
  }

  companion object {
    fun getInstance(project: Project): AccountManager = project.service()
  }
}

private class AccountNameValidator(private val provider: AiProvider) : InputValidatorEx {
  override fun getErrorText(inputString: String): String? {
    val name = inputString.trim()
    val isUsed = name.equals(CobaltAiBundle.message("account.default"), ignoreCase = true) ||
                 AiAccounts.getInstance().all(provider).any { it.name.equals(name, ignoreCase = true) }
    return if (isUsed) CobaltAiBundle.message("account.add.duplicate", name) else null
  }

  override fun checkInput(inputString: String): Boolean = inputString.isNotBlank() && getErrorText(inputString) == null

  override fun canClose(inputString: String): Boolean = checkInput(inputString)
}
