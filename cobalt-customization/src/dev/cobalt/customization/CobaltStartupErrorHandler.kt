package dev.cobalt.customization

import com.intellij.platform.ide.bootstrap.StartupErrorHandler
import java.awt.Desktop
import java.net.URI
import java.nio.file.Path
import java.util.ResourceBundle

/**
 * Handles "Report Problem" when the IDE cannot start. The VM option `ij.startup.error.handler.class` names this class.
 * It does not send the logs, because they can contain private data.
 */
@Suppress("unused")
class CobaltStartupErrorHandler : StartupErrorHandler {
  override fun uploadLogs(error: Throwable, logs: Path?): String {
    Desktop.getDesktop().browse(URI(errorIssueUrl(error.stackTraceToString(), additionalInfo = null).toExternalForm()))
    // `DynamicBundle` needs the application, and it does not exist here.
    return ResourceBundle.getBundle("messages.CobaltCustomizationBundle").getString("startup.error.report.opened")
  }
}
