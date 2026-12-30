package dev.cobalt.ai.account

import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.project.Project
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.util.text.StringUtil
import com.intellij.openapi.wm.ex.WelcomeScreenProjectProvider
import dev.cobalt.ai.CobaltAiBundle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Asks for the accounts when a project opens next to another window for the first time. */
internal class AccountQuestionActivity : ProjectActivity {
  override suspend fun execute(project: Project) {
    // The first use reads the accounts from disk, so it must not happen on the EDT.
    AiAccounts.getInstance()
    WindowAccounts.getInstance(project)
    withContext(Dispatchers.EDT) {
      if (WelcomeScreenProjectProvider.isWelcomeScreenProject(project) || WindowAccounts.getInstance(project).isChoiceMade) return@withContext
      // Two windows that open together must not ask about each other, so only an earlier window counts.
      val otherProject = ProjectManager.getInstance().openProjects
                           .takeWhile { it != project }
                           .lastOrNull { !WelcomeScreenProjectProvider.isWelcomeScreenProject(it) } ?: return@withContext
      // After a restart, the earlier window can open last. It must not get this question then.
      WindowAccounts.getInstance(otherProject).keepAccounts()
      ask(project, otherProject)
    }
  }

  private fun ask(project: Project, otherProject: Project) {
    val otherAccounts = WindowAccounts.getInstance(otherProject)
    val sameAccounts = AiProvider.entries.associateWith(otherAccounts::account)
    val text = CobaltAiBundle.message("account.question.text",
                                      otherAccounts.displayName(AiProvider.CLAUDE),
                                      otherAccounts.displayName(AiProvider.ANTIGRAVITY))
    val notification = NotificationGroupManager.getInstance().getNotificationGroup(NOTIFICATION_GROUP)
      .createNotification(StringUtil.escapeXmlEntities(CobaltAiBundle.message("account.question.title", otherProject.name)),
                          StringUtil.escapeXmlEntities(text),
                          NotificationType.INFORMATION)
    notification.isSuggestionType = true
    notification.addAction(NotificationAction.createSimple(CobaltAiBundle.message("account.question.same")) {
      sameAccounts.forEach { (provider, account) ->
        // The user can remove the account while the question is open.
        WindowAccounts.getInstance(project).use(provider, account?.let { AiAccounts.getInstance().find(provider, it.id) })
      }
    })
    notification.addAction(NotificationAction.createSimple(CobaltAiBundle.message("account.question.different")) {
      createAccountPopup(project).showCenteredInCurrentWindow(project)
    })
    val connection = ApplicationManager.getApplication().messageBus.connect()
    connection.subscribe(WindowAccountListener.TOPIC, WindowAccountListener { changedProject, _, _ ->
      if (changedProject == project || changedProject == otherProject) notification.expire()
      if (changedProject == otherProject) ask(project, otherProject)
    })
    notification.whenExpired(connection::disconnect)
    notification.notify(project)
  }
}
