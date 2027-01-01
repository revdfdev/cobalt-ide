package dev.cobalt.workspace

import com.intellij.ide.AppLifecycleListener
import com.intellij.ide.RecentProjectsManager
import com.intellij.openapi.wm.ex.WelcomeScreenProjectProvider
import kotlin.io.path.invariantSeparatorsPathString

/**
 * Removes the folder of the new welcome screen, `CobaltHome`, from the recent projects.
 * Earlier builds opened that folder as a project. Without this, the IDE reopens it at the start as an ordinary project.
 * The platform reopens the last projects after this event.
 */
internal class ForgetWelcomeProjectListener : AppLifecycleListener {
  override fun appFrameCreated(commandLineArgs: List<String>) {
    val path = WelcomeScreenProjectProvider.getWelcomeScreenProjectPath() ?: return
    RecentProjectsManager.getInstance().removePath(path.invariantSeparatorsPathString)
  }
}
