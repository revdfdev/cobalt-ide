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
import java.nio.file.Files
import java.nio.file.Path

private const val LAST_DIR_KEY = "cobalt.workspace.lastDir"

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

  fun serializeWorkspace(folders: List<WorkspaceFolder>): String = buildString {
    append("{\n  \"folders\": [\n")
    folders.forEachIndexed { idx, folder ->
      append("    { \"name\": \"")
      append(escapeJson(folder.name))
      append("\", \"path\": \"")
      append(escapeJson(folder.path))
      append("\" }")
      if (idx < folders.lastIndex) append(",")
      append("\n")
    }
    append("  ]\n}\n")
  }

  fun parseWorkspace(content: String): List<WorkspaceFolder> {
    val pathRegex = Regex(""""path"\s*:\s*"((?:\\.|[^"\\])*)"""")
    val nameRegex = Regex(""""name"\s*:\s*"((?:\\.|[^"\\])*)"""")
    val objectRegex = Regex("""\{[^{}]*}""")
    val folders = mutableListOf<WorkspaceFolder>()
    for (obj in objectRegex.findAll(content)) {
      val text = obj.value
      val rawPath = pathRegex.find(text)?.groupValues?.get(1) ?: continue
      val path = unescapeJson(rawPath)
      val rawName = nameRegex.find(text)?.groupValues?.get(1)
      val name = rawName?.let(::unescapeJson) ?: Path.of(path).fileName?.toString().orEmpty()
      if (path.isNotBlank()) {
        folders.add(WorkspaceFolder(name, path))
      }
    }
    return folders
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

  private fun escapeJson(value: String): String = buildString(value.length) {
    for (ch in value) {
      when (ch) {
        '\\' -> append("\\\\")
        '"' -> append("\\\"")
        '\n' -> append("\\n")
        '\r' -> append("\\r")
        '\t' -> append("\\t")
        else -> append(ch)
      }
    }
  }

  private fun unescapeJson(value: String): String = buildString(value.length) {
    var i = 0
    while (i < value.length) {
      val ch = value[i]
      if (ch == '\\' && i + 1 < value.length) {
        when (value[i + 1]) {
          '\\' -> append('\\')
          '"' -> append('"')
          'n' -> append('\n')
          'r' -> append('\r')
          't' -> append('\t')
          else -> append(value[i + 1])
        }
        i += 2
      } else {
        append(ch)
        i++
      }
    }
  }
}
