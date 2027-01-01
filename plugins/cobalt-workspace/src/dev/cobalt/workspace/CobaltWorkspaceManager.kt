package dev.cobalt.workspace

import com.intellij.ide.util.PropertiesComponent
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.module.EmptyModuleType
import com.intellij.openapi.module.Module
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.util.concurrency.annotations.RequiresEdt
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

  /** The content roots that no other content root contains. The Explorer shows each of them as a workspace folder. */
  fun topLevelFolders(project: Project): List<VirtualFile> {
    val roots = ProjectRootManager.getInstance(project).contentRoots
    return roots.filter { root -> roots.none { other -> VfsUtilCore.isAncestor(other, root, true) } }
  }

  fun isWorkspaceFolder(project: Project, file: VirtualFile): Boolean =
    file.isDirectory && file in topLevelFolders(project)

  /** Attaches [dir] as a new module. Returns `null` when [dir] is not a directory or is already a folder of the project. */
  @RequiresEdt
  fun addFolder(project: Project, dir: VirtualFile): Module? {
    if (!dir.isDirectory) return null
    val target = normalizePath(dir.path)
    val alreadyAttached = ModuleManager.getInstance(project).modules.any { module ->
      ModuleRootManager.getInstance(module).contentRoots.any { normalizePath(it.path) == target }
    }
    if (alreadyAttached) return null

    emptyProjectModule(project, target)?.let { module ->
      WriteAction.run<RuntimeException> {
        val rootModel = ModuleRootManager.getInstance(module).modifiableModel
        rootModel.addContentEntry(dir)
        rootModel.commit()
      }
      rememberDir(dir.parent ?: dir)
      return module
    }

    val moduleName = uniqueModuleName(project, dir.name)
    val moduleFilePath = workspaceDir(project).resolve("$moduleName.iml")
    Files.createDirectories(moduleFilePath.parent)
    // No loaded module has this name, so a file with this name is left from a folder that the platform removed.
    Files.deleteIfExists(moduleFilePath)

    val module = WriteAction.compute<Module, RuntimeException> {
      val moduleModel = ModuleManager.getInstance(project).getModifiableModel()
      val module = moduleModel.newModule(moduleFilePath.toString(), EmptyModuleType.EMPTY_MODULE)
      moduleModel.commit()

      val rootModel = ModuleRootManager.getInstance(module).modifiableModel
      val url = VfsUtilCore.pathToUrl(dir.path)
      rootModel.addContentEntry(url)
      rootModel.commit()
      module
    }
    rememberDir(dir.parent ?: dir)
    return module
  }

  /**
   * Removes [dir] and each content root inside it from the workspace. The files on disk stay.
   * A module that [addFolder] made goes away with its last folder. Any other module stays with no folder, so `.idea` keeps its settings.
   */
  @RequiresEdt
  fun removeFolder(project: Project, dir: VirtualFile): Boolean {
    val modules = ModuleManager.getInstance(project).modules.filter { module ->
      ModuleRootManager.getInstance(module).contentEntries.any { VfsUtilCore.isEqualOrAncestor(dir.url, it.url) }
    }
    if (modules.isEmpty()) return false

    val moduleFiles = mutableListOf<Path>()
    WriteAction.run<RuntimeException> {
      val modulesToDispose = mutableListOf<Module>()
      for (module in modules) {
        val rootModel = ModuleRootManager.getInstance(module).modifiableModel
        for (entry in rootModel.contentEntries) {
          if (VfsUtilCore.isEqualOrAncestor(dir.url, entry.url)) {
            rootModel.removeContentEntry(entry)
          }
        }
        val empty = rootModel.contentEntries.isEmpty()
        rootModel.commit()
        if (empty && isWorkspaceModule(project, module)) {
          modulesToDispose.add(module)
        }
      }
      if (modulesToDispose.isNotEmpty()) {
        val moduleModel = ModuleManager.getInstance(project).getModifiableModel()
        for (module in modulesToDispose) {
          moduleFiles.add(Path.of(module.moduleFilePath))
          moduleModel.disposeModule(module)
        }
        moduleModel.commit()
      }
    }
    // A module file that stays behind would come back as the module of the next folder with the same name.
    for (moduleFile in moduleFiles) {
      Files.deleteIfExists(moduleFile)
    }
    return true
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

  private fun workspaceDir(project: Project): Path =
    project.basePath?.let { Path.of(it, ".idea", "cobalt-workspace") }
    ?: PathManager.getSystemDir().resolve("cobalt-workspace").resolve(project.locationHash)

  /** The module of the project folder after [removeFolder] removed that folder: its file is in `.idea`, and it has no folder. */
  private fun emptyProjectModule(project: Project, target: String): Module? {
    val basePath = project.basePath ?: return null
    if (normalizePath(basePath) != target) return null
    val dotIdea = Path.of(normalizePath(basePath), Project.DIRECTORY_STORE_FOLDER)
    return ModuleManager.getInstance(project).modules.find { module ->
      Path.of(normalizePath(module.moduleFilePath)).parent == dotIdea && ModuleRootManager.getInstance(module).contentEntries.isEmpty()
    }
  }

  private fun isWorkspaceModule(project: Project, module: Module): Boolean =
    Path.of(normalizePath(module.moduleFilePath)).startsWith(normalizePath(workspaceDir(project).toString()))

  private fun uniqueModuleName(project: Project, baseName: String): String {
    val manager = ModuleManager.getInstance(project)
    val sanitized = baseName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "folder" }
    if (manager.findModuleByName(sanitized) == null) return sanitized
    var i = 2
    while (manager.findModuleByName("$sanitized-$i") != null) i++
    return "$sanitized-$i"
  }

  private fun normalizePath(path: String): String =
    runCatching { Path.of(path).toAbsolutePath().normalize().toString() }.getOrDefault(path)
}
