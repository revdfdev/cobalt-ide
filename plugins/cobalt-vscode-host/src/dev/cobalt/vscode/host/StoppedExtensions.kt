package dev.cobalt.vscode.host

import com.intellij.openapi.components.SerializablePersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.StoragePathMacros
import com.intellij.openapi.components.service
import com.intellij.openapi.project.Project
import dev.cobalt.vscode.store.InstalledVsCodeExtension

/** The extensions that the user stopped in this project. They do not start with the project. */
@Service(Service.Level.PROJECT)
@State(name = "CobaltStoppedExtensions", storages = [Storage(StoragePathMacros.WORKSPACE_FILE)])
internal class StoppedExtensions : SerializablePersistentStateComponent<StoppedExtensions.StoppedIds>(StoppedIds()) {
  data class StoppedIds(@JvmField val ids: List<String> = emptyList())

  fun setStopped(id: String, isStopped: Boolean) {
    updateState { StoppedIds(if (isStopped) (it.ids + id).distinct() else it.ids - id) }
  }

  /** A theme or a language package has no code, so there is nothing to start. */
  fun startsWithProject(extension: InstalledVsCodeExtension): Boolean = extension.main.isNotBlank() && extension.id !in state.ids

  companion object {
    fun getInstance(project: Project): StoppedExtensions = project.service()
  }
}
