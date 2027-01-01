package dev.cobalt.workspace

import com.intellij.ide.projectView.ProjectView
import com.intellij.ide.projectView.impl.ProjectViewPane
import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.project.ProjectManager
import com.intellij.util.concurrency.annotations.RequiresEdt

private const val LAYOUT_KEY = "cobalt.layout"

/**
 * How the side bar shows the files of a project.
 * The user picks the layout in the welcome window or in the settings, and the Project view dropdown switches it for one project.
 */
internal enum class CobaltLayout(val paneId: String, val textKey: String) {
  EXPLORER(CobaltExplorerPane.ID, "layout.explorer"),
  PROJECT(ProjectViewPane.ID, "layout.project");

  companion object {
    /** `null` until the user picks a layout. */
    fun chosen(): CobaltLayout? {
      val name = PropertiesComponent.getInstance().getValue(LAYOUT_KEY) ?: return null
      return entries.find { it.name == name }
    }

    /** The layout of a user who did not pick one is the IntelliJ Project view. */
    fun current(): CobaltLayout = chosen() ?: PROJECT

    /** Saves [layout] and shows it in every open project. */
    @RequiresEdt
    fun choose(layout: CobaltLayout) {
      PropertiesComponent.getInstance().setValue(LAYOUT_KEY, layout.name)
      for (project in ProjectManager.getInstance().openProjects) {
        if (!project.isDisposed) {
          ProjectView.getInstance(project).changeView(layout.paneId)
        }
      }
    }
  }
}
