package dev.cobalt.customization

import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.updateSettings.impl.PatchInfo
import com.intellij.openapi.util.BuildNumber
import com.intellij.platform.ide.customization.ExternalProductResourceUrls
import com.intellij.util.Url
import com.intellij.util.Urls
import com.intellij.util.system.CpuArch

private const val REPOSITORY_URL = "https://github.com/revdfdev/cobalt-ide"

/** The tag build uploads `updates.xml` and the patches to the GitHub release with this tag. */
private const val UPDATES_URL = "$REPOSITORY_URL/releases/download/updates/"

/**
 * The update check reads `updates.xml` of the `updates` release on GitHub.
 * The URLs send no parameters about the user or the machine.
 */
internal class CobaltExternalResourceUrls : ExternalProductResourceUrls {
  override val updateMetadataUrl: Url
    get() = Urls.newFromEncoded(System.getProperty("idea.updates.url", "${UPDATES_URL}updates.xml"))

  override fun computePatchUrl(from: BuildNumber, to: BuildNumber): Url {
    val productCode = ApplicationInfo.getInstance().build.productCode
    val fileName = patchFileName(productCode, from, to, CpuArch.isArm64(), PatchInfo.OS_SUFFIX)
    return Urls.newFromEncoded(System.getProperty("idea.patches.url", UPDATES_URL)).resolve(fileName)
  }

  override val bugReportUrl: (String) -> Url
    get() = { description -> newIssueUrl(title = "", body = description) }

  override val downloadPageUrl: Url
    get() = Urls.newFromEncoded("$REPOSITORY_URL/releases")

  override val gettingStartedPageUrl: Url
    get() = Urls.newFromEncoded("$REPOSITORY_URL/blob/master/README.md")
}

/** The name that the tag build gives a patch, for example `CB-271.100-271.105-patch-unix.jar`. */
internal fun patchFileName(productCode: String, from: BuildNumber, to: BuildNumber, arm64: Boolean, osSuffix: String): String {
  val runtime = if (arm64) "-aarch64" else ""
  return "$productCode-${from.withoutProductCode().asString()}-${to.withoutProductCode().asString()}-patch$runtime-$osSuffix.jar"
}

internal fun newIssueUrl(title: String, body: String): Url =
  Urls.newFromEncoded("$REPOSITORY_URL/issues/new").addParameters(mapOf("title" to title, "body" to body))
