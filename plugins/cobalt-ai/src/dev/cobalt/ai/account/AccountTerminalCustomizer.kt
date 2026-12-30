package dev.cobalt.ai.account

import com.intellij.openapi.project.Project
import com.intellij.platform.eel.provider.LocalEelDescriptor
import org.jetbrains.plugins.terminal.startup.MutableShellExecOptions
import org.jetbrains.plugins.terminal.startup.ShellExecOptionsCustomizer

/** Gives the Claude account of the window to each new terminal. The account folder exists on this computer only. */
internal class AccountTerminalCustomizer : ShellExecOptionsCustomizer {
  override fun customizeExecOptions(project: Project, shellExecOptions: MutableShellExecOptions) {
    if (shellExecOptions.eelDescriptor != LocalEelDescriptor) return
    AccountEnvironment.forWindow(project, AiProvider.CLAUDE).forEach(shellExecOptions::setEnvironmentVariable)
  }
}
