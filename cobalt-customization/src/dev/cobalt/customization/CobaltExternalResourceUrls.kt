package dev.cobalt.customization

import com.intellij.platform.ide.customization.ExternalProductResourceUrls
import com.intellij.util.Url
import com.intellij.util.Urls

private const val REPOSITORY_URL = "https://github.com/revdfdev/cobalt-ide"

/** There is no `updateMetadataUrl`, so the IDE does not offer the updates of a different product. */
internal class CobaltExternalResourceUrls : ExternalProductResourceUrls {
  override val bugReportUrl: (String) -> Url
    get() = { description -> newIssueUrl(title = "", body = description) }

  override val downloadPageUrl: Url
    get() = Urls.newFromEncoded("$REPOSITORY_URL/releases")

  override val gettingStartedPageUrl: Url
    get() = Urls.newFromEncoded("$REPOSITORY_URL/blob/master/README.md")
}

internal fun newIssueUrl(title: String, body: String): Url =
  Urls.newFromEncoded("$REPOSITORY_URL/issues/new").addParameters(mapOf("title" to title, "body" to body))
