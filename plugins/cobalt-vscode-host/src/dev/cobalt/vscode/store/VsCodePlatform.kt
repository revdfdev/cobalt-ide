package dev.cobalt.vscode.store

import com.intellij.util.system.CpuArch
import com.intellij.util.system.OS

/** The name of a package that runs on all systems. */
internal const val UNIVERSAL_PLATFORM: String = "universal"

/** Returns the name that VS Code uses for this system in its packages. */
internal fun currentPlatform(): String? {
  val os = when (OS.CURRENT) {
    OS.Linux -> "linux"
    OS.macOS -> "darwin"
    OS.Windows -> "win32"
    else -> return null
  }
  val arch = when (CpuArch.CURRENT) {
    CpuArch.X86_64 -> "x64"
    CpuArch.ARM64 -> "arm64"
    else -> return null
  }
  return "$os-$arch"
}
