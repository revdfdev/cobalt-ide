// Copyright 2000-2026 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license.
package org.jetbrains.intellij.build

import com.intellij.platform.buildScripts.licenses.LibraryLicense
import org.jetbrains.intellij.build.BuildPaths.Companion.COMMUNITY_ROOT
import org.jetbrains.intellij.build.dependencies.extractFileToCacheLocation
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat

private const val GITUI_VERSION = "0.28.1"
private const val GITUI_RELEASE_URL = "https://github.com/gitui-org/gitui/releases/download/v$GITUI_VERSION"

internal val GITUI_LICENSE: LibraryLicense =
  LibraryLicense(name = "gitui", version = GITUI_VERSION, attachedTo = "intellij.cobalt.vcs", url = "https://github.com/gitui-org/gitui")
    .mit("https://github.com/gitui-org/gitui/blob/v$GITUI_VERSION/LICENSE.md")
    .copyrightText("Copyright (c) 2025 gitui-org")

private class GituiArchive(@JvmField val name: String, @JvmField val sha256: String)

/** Returns the `gitui` program for the terminal of the IDE, with its license. Update the checksums together with the version. */
internal fun gituiDistFiles(os: OsFamily, arch: JvmArchitecture): List<OsSpecificDistFile> {
  val archive = when (os) {
    // There is no release for Windows on ARM. That system runs x64 programs.
    OsFamily.WINDOWS -> GituiArchive("gitui-win.tar.gz", "fab116ccdf9ae4e17378db912d76cc26e60aefd2226f44e665120dea166867e4")
    OsFamily.MACOS -> when (arch) {
      JvmArchitecture.x64 -> GituiArchive("gitui-mac-x86.tar.gz", "27e2f558ca7ebbc7b5fc4c1f61285355d2ea4735610e906579e5b3c8736e7685")
      JvmArchitecture.aarch64 -> GituiArchive("gitui-mac.tar.gz", "3b519a593383841289361bacf579d4a222169aa7ebbdeae6cc449d488d8bb967")
    }
    OsFamily.LINUX -> when (arch) {
      JvmArchitecture.x64 -> GituiArchive("gitui-linux-x86_64.tar.gz", "f6149b9ae203397158b0c89c13cfde718e7121d3d3cd2ebc597f93d6628d9b5b")
      JvmArchitecture.aarch64 -> GituiArchive("gitui-linux-aarch64.tar.gz", "2a640da05b73e9152a7bf92bfd7c23acd9d60438f4f2cabb62357014a5fd7c28")
    }
    OsFamily.OHOS -> return emptyList()
  }
  val binaryName = if (os == OsFamily.WINDOWS) "gitui.exe" else "gitui"
  return listOf(
    OsSpecificDistFile(label = "$GITUI_RELEASE_URL/${archive.name}", relativePath = "bin/$binaryName", executable = true) {
      downloadGitui(archive).resolve(binaryName)
    },
    OsSpecificDistFile(label = "@community//:build/cobalt-licenses/gitui-LICENSE.txt", relativePath = "license/gitui-LICENSE.txt") {
      COMMUNITY_ROOT.communityRoot.resolve("build/cobalt-licenses/gitui-LICENSE.txt")
    },
  )
}

private fun downloadGitui(archive: GituiArchive): Path {
  val file = downloadFileToCacheLocation("$GITUI_RELEASE_URL/${archive.name}", COMMUNITY_ROOT)
  val actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)))
  check(actual == archive.sha256) { "Wrong checksum of ${archive.name}: expected ${archive.sha256}, got $actual" }
  return extractFileToCacheLocation(archiveFile = file, communityRoot = COMMUNITY_ROOT)
}
