package dev.cobalt.customization

import com.intellij.ide.BrowserUtil
import com.intellij.openapi.application.impl.ApplicationInfoImpl
import com.intellij.openapi.diagnostic.ErrorReportSubmitter
import com.intellij.openapi.diagnostic.IdeaLoggingEvent
import com.intellij.openapi.diagnostic.SubmittedReportInfo
import com.intellij.openapi.util.SystemInfo
import com.intellij.util.Consumer
import com.intellij.util.Url
import java.awt.Component

/** GitHub refuses an address that is longer than about 8000 characters. */
private const val MAX_TRACE_CHARS = 4000
private const val MAX_TITLE_CHARS = 120

/** Opens a filled-in GitHub issue. The user reads and submits it. */
internal class CobaltErrorReportSubmitter : ErrorReportSubmitter() {
  override fun getReportActionText(): String = CobaltCustomizationBundle.message("error.report.action")

  override fun getPrivacyNoticeText(): String = CobaltCustomizationBundle.message("error.report.privacy")

  override fun submit(
    events: Array<IdeaLoggingEvent>,
    additionalInfo: String?,
    parentComponent: Component,
    consumer: Consumer<in SubmittedReportInfo>,
  ): Boolean {
    BrowserUtil.browse(errorIssueUrl(events.first().throwableText, additionalInfo).toExternalForm())
    consumer.consume(SubmittedReportInfo(SubmittedReportInfo.SubmissionStatus.NEW_ISSUE))
    return true
  }
}

/** The startup error window also calls this function, so it must work without the application. */
internal fun errorIssueUrl(trace: String, additionalInfo: String?): Url {
  val body = buildString {
    if (!additionalInfo.isNullOrBlank()) appendLine(additionalInfo).appendLine()
    appendLine("Build: ${ApplicationInfoImpl.getShadowInstance().build.asString()}")
    appendLine("OS: ${SystemInfo.OS_NAME} ${SystemInfo.OS_VERSION} ${SystemInfo.OS_ARCH}")
    appendLine().appendLine("```").appendLine(trace.take(MAX_TRACE_CHARS)).appendLine("```")
  }
  return newIssueUrl(title = trace.lineSequence().first().take(MAX_TITLE_CHARS), body = body)
}
