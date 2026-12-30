package dev.cobalt.vscode.exthost

import com.google.gson.JsonParseException
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.components.serviceIfCreated
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.SimpleListCellRenderer
import dev.cobalt.vscode.CobaltVsCodeBundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Path

private val LOG = logger<ExtensionHostTrial>()

/** The folder of an unpacked VS Code server. Without it, Cobalt uses only its own host. */
private const val HOST_PROPERTY = "cobalt.vscode.exthost.path"

/** A folder with one folder for each unpacked extension. */
private const val EXTENSIONS_PROPERTY = "cobalt.vscode.exthost.extensions"

/** Runs the extension host of VS Code next to the host of Cobalt until it can replace that one. */
@Service(Service.Level.PROJECT)
internal class ExtensionHostTrial(private val project: Project, private val scope: CoroutineScope) {
  @Volatile
  private var session: ExtensionHostSession? = null

  val commands: List<ExtensionCommand> get() = session?.commands().orEmpty()

  private fun start(hostHome: Path, extensionsFolder: Path) {
    scope.launch {
      try {
        val extensions = withContext(Dispatchers.IO) { ExtensionDescription.readAll(extensionsFolder) }
        val userData = Path.of(System.getProperty("user.home"), ".cobalt", "vscode-user-data")
        val newSession = ExtensionHostSession(project, hostHome, userData, extensions)
        newSession.run { session = newSession }
      }
      catch (e: TimeoutCancellationException) {
        LOG.warn("The VS Code extension host did not connect in time", e)
      }
      catch (e: IOException) {
        LOG.warn("The VS Code extension host failed", e)
      }
      catch (e: JsonParseException) {
        LOG.warn("The VS Code extension host failed", e)
      }
      catch (e: ExtensionHostException) {
        LOG.warn("The VS Code extension host failed", e)
      }
      finally {
        session = null
      }
    }
  }

  fun runCommand(command: ExtensionCommand) {
    val session = session ?: return
    scope.launch {
      try {
        session.runCommand(command.id)
      }
      catch (e: ExtensionHostException) {
        val text = CobaltVsCodeBundle.message("vscode.command.failed", command.title, StringUtil.escapeXmlEntities(e.message.orEmpty()))
        NotificationGroupManager.getInstance().getNotificationGroup("Cobalt VS Code Host").createNotification(text, NotificationType.ERROR).notify(project)
      }
    }
  }

  companion object {
    fun startIfEnabled(project: Project) {
      val hostHome = System.getProperty(HOST_PROPERTY) ?: return
      val extensions = System.getProperty(EXTENSIONS_PROPERTY) ?: return
      project.service<ExtensionHostTrial>().start(Path.of(hostHome), Path.of(extensions))
    }
  }
}

internal class RunVsCodeCommandAction : DumbAwareAction() {
  override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

  override fun update(e: AnActionEvent) {
    e.presentation.isEnabledAndVisible = e.project?.serviceIfCreated<ExtensionHostTrial>()?.commands?.isNotEmpty() == true
  }

  override fun actionPerformed(e: AnActionEvent) {
    val project = e.project ?: return
    val trial = project.service<ExtensionHostTrial>()
    JBPopupFactory.getInstance().createPopupChooserBuilder(trial.commands)
      .setTitle(CobaltVsCodeBundle.message("vscode.command.popup.title"))
      .setRenderer(SimpleListCellRenderer.create("", ExtensionCommand::title))
      .setNamerForFiltering(ExtensionCommand::title)
      .setItemChosenCallback(trial::runCommand)
      .createPopup()
      .showCenteredInCurrentWindow(project)
  }
}
