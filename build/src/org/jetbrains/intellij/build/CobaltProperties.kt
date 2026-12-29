// Copyright 2000-2026 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.
package org.jetbrains.intellij.build

import kotlinx.collections.immutable.persistentListOf
import org.jetbrains.intellij.build.BuildPaths.Companion.COMMUNITY_ROOT
import org.jetbrains.intellij.build.impl.createBuildContext
import java.nio.file.Path

internal fun createCobaltBuildContext(
  options: BuildOptions,
  projectHome: Path = COMMUNITY_ROOT.communityRoot,
  lifetime: BuildLifetime,
): BuildContext {
  return createBuildContext(
    projectHome = projectHome,
    productProperties = CobaltProperties(COMMUNITY_ROOT.communityRoot),
    setupTracer = true,
    options = options,
    lifetime = lifetime,
  )
}

/**
 * Product properties for Cobalt, a branded polyglot IDE built on top of IntelliJ IDEA Community.
 * Keeps Java/Kotlin/Maven/Gradle support intact and isolates branding in `cobalt-customization/`.
 */
open class CobaltProperties(private val communityHomeDir: Path) : IdeaCommunityProperties(communityHomeDir) {
  init {
    platformPrefix = "Cobalt"
    applicationInfoModule = "intellij.cobalt.customization"
    imagesDirectoryPath = communityHomeDir.resolve("build/cobalt-images")

    productLayout.productImplementationModules = listOf(
      "intellij.platform.starter",
      "intellij.cobalt.customization",
    )

    productLayout.bundledPluginModules = productLayout.bundledPluginModules.addAll(
      listOf(
        "intellij.cobalt.go",
        "intellij.cobalt.rust",
        "intellij.cobalt.erlang",
        "intellij.cobalt.web",
        "intellij.cobalt.ocaml",
        "intellij.cobalt.cpp",
      ),
    )

    productLayout.buildAllCompatiblePlugins = false
    baseDownloadUrl = "https://github.com/revdfdev/cobalt-ide/releases"
    buildSourcesArchive = false
    additionalVmOptions = persistentListOf("-Dllm.show.ai.promotion.window.on.start=false")
  }

  override val baseFileName: String
    get() = "cobalt"

  override fun createWindowsCustomizer(projectHome: Path): WindowsDistributionCustomizer =
    ideaCommunityWindowsCustomizer(communityHomeDir) {
      fullName { "Cobalt" }
      installDirName = "Cobalt"
      fileAssociations = listOf("java", "gradle", "groovy", "kt", "kts", "pom", "go", "rs", "js", "mjs", "cjs", "ts", "jsx", "tsx", "erl", "hrl", "escript", "ml", "mli")
    }

  override fun createMacCustomizer(projectHome: Path): MacDistributionCustomizer =
    ideaCommunityMacCustomizer(communityHomeDir) {
      urlSchemes = listOf("cobalt")
      bundleIdentifier = "dev.cobalt.ide"
      rootDirectoryName { _, _ -> "Cobalt.app" }
    }

  override fun createLinuxCustomizer(projectHome: Path): LinuxDistributionCustomizer =
    ideaCommunityLinuxCustomizer(communityHomeDir) {
      rootDirectoryName { _, _ -> "cobalt" }
    }

  override fun getSystemSelector(appInfo: ApplicationInfoProperties, buildNumber: String): String {
    return "Cobalt${appInfo.majorVersion}.${appInfo.minorVersionMainPart}"
  }

  override fun getBaseArtifactName(appInfo: ApplicationInfoProperties, buildNumber: String): String =
    "cobalt-$buildNumber"

  override fun getOutputDirectoryName(appInfo: ApplicationInfoProperties): String = "cobalt"
}
