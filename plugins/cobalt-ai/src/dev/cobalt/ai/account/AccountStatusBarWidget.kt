package dev.cobalt.ai.account

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.JBPopup
import com.intellij.openapi.wm.StatusBar
import com.intellij.openapi.wm.StatusBarWidget
import com.intellij.openapi.wm.StatusBarWidgetFactory
import com.intellij.openapi.wm.ex.WelcomeScreenProjectProvider
import dev.cobalt.ai.CobaltAiBundle

private const val WIDGET_ID = "Cobalt.AiAccounts"

internal class AccountStatusBarWidgetFactory : StatusBarWidgetFactory {
  override fun getId(): String = WIDGET_ID

  override fun getDisplayName(): String = CobaltAiBundle.message("account.popup.title")

  override fun isAvailable(project: Project): Boolean = !WelcomeScreenProjectProvider.isWelcomeScreenProject(project)

  override fun createWidget(project: Project): StatusBarWidget = AccountStatusBarWidget(project)
}

private class AccountStatusBarWidget(private val project: Project) : StatusBarWidget, StatusBarWidget.MultipleTextValuesPresentation {
  override fun ID(): String = WIDGET_ID

  override fun getPresentation(): StatusBarWidget.WidgetPresentation = this

  override fun install(statusBar: StatusBar) {
    ApplicationManager.getApplication().messageBus.connect(this).subscribe(WindowAccountListener.TOPIC, WindowAccountListener { changedProject, _, _ ->
      if (changedProject == project) statusBar.updateWidget(WIDGET_ID)
    })
  }

  override fun getSelectedValue(): String {
    val accounts = WindowAccounts.getInstance(project)
    return CobaltAiBundle.message("account.widget.text", accounts.displayName(AiProvider.CLAUDE), accounts.displayName(AiProvider.ANTIGRAVITY))
  }

  override fun getTooltipText(): String = CobaltAiBundle.message("account.widget.tooltip")

  override fun getPopup(): JBPopup = createAccountPopup(project)
}
