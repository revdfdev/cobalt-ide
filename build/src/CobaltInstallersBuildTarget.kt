// Copyright 2000-2026 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.

import org.jetbrains.annotations.ApiStatus
import org.jetbrains.intellij.build.BuildLifetime
import org.jetbrains.intellij.build.BuildOptions
import org.jetbrains.intellij.build.OsFamily
import org.jetbrains.intellij.build.createCobaltBuildContext
import org.jetbrains.intellij.build.impl.buildDistributions

@ApiStatus.Internal
object CobaltInstallersBuildTarget {
  val OPTIONS: BuildOptions = BuildOptions().apply {
    incrementalCompilation = true
    useCompiledClassesFromProjectOutput = false
    buildStepsToSkip += BuildOptions.MAC_SIGN_STEP
    buildStepsToSkip += BuildOptions.WIN_SIGN_STEP
    // Avoids upstream AppUIUtil.removeTraceConsents crash on immutable empty consents during headless traverseUI.
    buildStepsToSkip += BuildOptions.SEARCHABLE_OPTIONS_INDEX_STEP
    // The release holds only the .tar.gz, the .exe and the macOS files.
    buildStepsToSkip += BuildOptions.WINDOWS_ZIP_STEP
    buildStepsToSkip += BuildOptions.CROSS_PLATFORM_DISTRIBUTION_STEP
    buildStepsToSkip += BuildOptions.MAVEN_ARTIFACTS_STEP
    buildStepsToSkip += BuildOptions.DOC_AUTHORING_ASSETS_STEP
    if (OsFamily.currentOs == OsFamily.MACOS) {
      buildStepsToSkip += BuildOptions.WINDOWS_EXE_INSTALLER_STEP
    }
  }

  @JvmStatic
  fun main(args: Array<String>) {
    BuildLifetime().use { lifetime ->
      val context = createCobaltBuildContext(OPTIONS, lifetime = lifetime)
      context.compileModules(moduleNames = null, includingTestsInModules = emptyList())
      buildDistributions(context)
    }
  }
}
