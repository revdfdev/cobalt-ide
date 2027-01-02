package dev.cobalt.workspace

import com.intellij.ide.util.PropertiesComponent
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.readAction
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.platform.attachToProjectAsync
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.nio.file.Files
import java.nio.file.Path

private const val LAST_DIR_KEY = "cobalt.workspace.lastDir"

private val WORKSPACE_JSON = Json { prettyPrint = true }

/** A `.cobalt-workspace` file that Cobalt cannot read, with the reason for the user. */
class WorkspaceFileException(message: String) : Exception(message)

data class WorkspaceFolder(val name: String, val path: String)

object CobaltWorkspaceManager {
  fun lastDir(): VirtualFile? {
    val saved = PropertiesComponent.getInstance().getValue(LAST_DIR_KEY) ?: return null
    val path = runCatching { Path.of(saved) }.getOrNull() ?: return null
    if (!Files.exists(path)) return null
    return LocalFileSystem.getInstance().findFileByNioFile(path)
  }

  fun rememberDir(file: VirtualFile) {
    val dir = if (file.isDirectory) file else file.parent ?: return
    PropertiesComponent.getInstance().setValue(LAST_DIR_KEY, dir.path)
  }

  fun rememberDir(dir: Path) {
    PropertiesComponent.getInstance().setValue(LAST_DIR_KEY, dir.toString())
  }

  fun listFolders(project: Project): List<WorkspaceFolder> {
    val seen = LinkedHashSet<String>()
    val result = mutableListOf<WorkspaceFolder>()
    for (module in ModuleManager.getInstance(project).modules) {
      for (root in ModuleRootManager.getInstance(module).contentRoots) {
        val normalized = normalizePath(root.path)
        if (seen.add(normalized)) {
          result.add(WorkspaceFolder(root.name, root.path))
        }
      }
    }
    return result
  }

  /** Whether [dir] is already a content root of a module of [project]. */
  suspend fun isAttached(project: Project, dir: Path): Boolean {
    val target = normalizePath(dir.toString())
    return readAction {
      ModuleManager.getInstance(project).modules.any { module ->
        ModuleRootManager.getInstance(module).contentRoots.any { normalizePath(it.path) == target }
      }
    }
  }

  /**
   * Attaches [dir] to [project] with the platform attach processors, as the open dialog of GoLand and PyCharm does.
   * A folder with `.idea` adds its own module. A folder without `.idea` gets one, and the directory configurators set it up.
   * Returns `false` when no processor attached the folder.
   */
  suspend fun attachFolder(project: Project, dir: Path): Boolean {
    dir.parent?.let { rememberDir(it) }
    return attachToProjectAsync(projectToClose = project, projectDir = dir)
  }

  /** Writes the `.cobalt-workspace` file: a JSON object with a `folders` list of `name` and `path`. */
  fun serializeWorkspace(folders: List<WorkspaceFolder>): String {
    val root = buildJsonObject {
      put("folders", buildJsonArray {
        for (folder in folders) {
          add(buildJsonObject {
            put("name", folder.name)
            put("path", folder.path)
          })
        }
      })
    }
    return WORKSPACE_JSON.encodeToString(JsonElement.serializer(), root) + "\n"
  }

  /**
   * Reads the `.cobalt-workspace` file. A folder entry with no `path` is an error, so no folder is dropped with no message.
   * A missing `name` is the last part of the path.
   */
  @Throws(WorkspaceFileException::class)
  fun parseWorkspace(content: String): List<WorkspaceFolder> {
    val root = try {
      Json.parseToJsonElement(content)
    }
    catch (e: SerializationException) {
      throw WorkspaceFileException(CobaltWorkspaceBundle.message("workspace.file.syntax", e.message.orEmpty()))
    }
    val entries = ((root as? JsonObject)?.get("folders") as? JsonArray)
                  ?: throw WorkspaceFileException(CobaltWorkspaceBundle.message("workspace.file.no.folders"))
    return entries.mapIndexed { index, entry ->
      val folder = entry as? JsonObject ?: throw WorkspaceFileException(CobaltWorkspaceBundle.message("workspace.file.bad.folder", index + 1))
      val path = (folder["path"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
                 ?: throw WorkspaceFileException(CobaltWorkspaceBundle.message("workspace.file.bad.folder", index + 1))
      val name = (folder["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                 ?: runCatching { Path.of(path).fileName?.toString() }.getOrNull().orEmpty()
      WorkspaceFolder(name, path)
    }
  }

  fun notify(project: Project?, message: String, type: NotificationType = NotificationType.INFORMATION) {
    NotificationGroupManager.getInstance()
      .getNotificationGroup("Cobalt Workspace")
      ?.createNotification(CobaltWorkspaceBundle.message("workspace.notification.title"), message, type)
      ?.notify(project)
  }

  private fun normalizePath(path: String): String =
    runCatching { Path.of(path).toAbsolutePath().normalize().toString() }.getOrDefault(path)
}
