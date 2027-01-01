// Copyright 2000-2026 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.
package org.jetbrains.intellij.build

import com.intellij.platform.buildScripts.licenses.COMMUNITY_LICENSES_LIST
import kotlinx.collections.immutable.persistentListOf
import org.jetbrains.intellij.build.BuildPaths.Companion.COMMUNITY_ROOT
import org.jetbrains.intellij.build.impl.createBuildContext
import org.jetbrains.intellij.build.productLayout.ProductModulesContentSpec
import org.jetbrains.intellij.build.productLayout.productModules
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
    // Cobalt does not bundle Java Coverage, so the IDEA Community rules for its jars would match no file.
    classFileRules = listOf(
      communityHomeDir.resolve("build/class-file-rules/platform.json"),
      communityHomeDir.resolve("build/class-file-rules/cobalt.json"),
    )

    productLayout.productImplementationModules = listOf(
      "intellij.platform.starter",
      "intellij.cobalt.customization",
    )

    val cobaltRemovedPlugins = setOf(
      "intellij.featuresTrainer",
      "intellij.performanceTesting",
      "intellij.copyright",
      "intellij.keymap.eclipse",
      "intellij.keymap.visualStudio",
      "intellij.keymap.netbeans",
      "intellij.grazie",
      "intellij.mermaid",
      "intellij.eclipse",
      "intellij.testng",
      "intellij.java.i18n",
      "intellij.java.coverage",
      "intellij.java.decompiler",
      "intellij.javaFX.community",
      "intellij.groovy.live.templates",
      "intellij.vcs.git.commit.modal",
      "intellij.vcs.github.plugin",
      "intellij.vcs.gitlab",
    )

    productLayout.bundledPluginModules = productLayout.bundledPluginModules
      .removeAll { it in cobaltRemovedPlugins }
      .addAll(
        listOf(
          "intellij.cobalt.go",
          "intellij.cobalt.rust",
          "intellij.cobalt.erlang",
          "intellij.cobalt.web",
          "intellij.cobalt.ocaml",
          "intellij.cobalt.cpp",
          "intellij.cobalt.ai",
          "intellij.cobalt.workspace",
          "intellij.cobalt.vcs",
          "intellij.cobalt.db",
          "intellij.cobalt.run",
          "intellij.cobalt.vscode.host",
          "intellij.cobalt.debug",
        ),
      )

    allLibraryLicenses = COMMUNITY_LICENSES_LIST + GITUI_LICENSE
    productLayout.buildAllCompatiblePlugins = false
    baseDownloadUrl = "https://github.com/revdfdev/cobalt-ide/releases"
    buildSourcesArchive = false
    additionalVmOptions = persistentListOf(
      "-Dllm.show.ai.promotion.window.on.start=false",
      "-Didea.ultimate.features.hints.enabled=false",
      "-Dplatform.feedback=false",
      "-Dij.startup.error.handler.class=dev.cobalt.customization.CobaltStartupErrorHandler",
      "-Dij.startup.error.support.url=https://github.com/revdfdev/cobalt-ide/issues",
      // The new welcome screen of IDEA opens a project on a folder of the config directory.
      // Cobalt shows the classic welcome frame, and a project opens only when the user picks one.
      "-Didea.force.disable.non.modal.welcome.screen=true",
    )
  }

  override val baseFileName: String
    get() = "cobalt"

  /** The build generates the product descriptor from this function. It does not read `CobaltPlugin.xml`. */
  override fun getProductContentDescriptor(): ProductModulesContentSpec = productModules {
    include(super.getProductContentDescriptor())
    embeddedModule("intellij.cobalt.ide.customization")
  }

  override fun additionalOsSpecificFiles(os: OsFamily, arch: JvmArchitecture): List<OsSpecificDistFile> =
    super.additionalOsSpecificFiles(os, arch) + gituiDistFiles(os, arch)

  override fun createWindowsCustomizer(projectHome: Path): WindowsDistributionCustomizer =
    ideaCommunityWindowsCustomizer(communityHomeDir) {
      fullName { "Cobalt" }
      installDirName = "Cobalt"
      uninstallFeedbackUrl { null }
      fileAssociations = listOf("java", "gradle", "groovy", "kt", "kts", "pom", "go", "rs", "js", "mjs", "cjs", "ts", "jsx", "tsx", "erl", "hrl", "escript", "ml", "mli")
    }

  override fun createMacCustomizer(projectHome: Path): MacDistributionCustomizer =
    ideaCommunityMacCustomizer(communityHomeDir) {
      urlSchemes = listOf("cobalt")
      bundleIdentifier = "dev.cobalt.ide"
      rootDirectoryName { _, _ -> "Cobalt.app" }
      extraExecutables = persistentListOf("bin/gitui")
    }

  override fun createLinuxCustomizer(projectHome: Path): LinuxDistributionCustomizer =
    ideaCommunityLinuxCustomizer(communityHomeDir) {
      rootDirectoryName { _, _ -> "cobalt" }
      extraExecutables = persistentListOf("bin/gitui")
    }

  override fun getSystemSelector(appInfo: ApplicationInfoProperties, buildNumber: String): String {
    return "Cobalt${appInfo.majorVersion}.${appInfo.minorVersionMainPart}"
  }

  override fun getBaseArtifactName(appInfo: ApplicationInfoProperties, buildNumber: String): String =
    "cobalt-$buildNumber"

  override fun getOutputDirectoryName(appInfo: ApplicationInfoProperties): String = "cobalt"
}
