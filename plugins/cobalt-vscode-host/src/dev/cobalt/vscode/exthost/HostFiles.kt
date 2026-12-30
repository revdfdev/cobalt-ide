package dev.cobalt.vscode.exthost

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import com.intellij.openapi.util.io.NioFiles
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.util.system.OS
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.AccessDeniedException
import java.nio.file.DirectoryNotEmptyException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.NotDirectoryException
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes

private const val TYPE_UNKNOWN = 0
private const val TYPE_FILE = 1
private const val TYPE_FOLDER = 2
private const val TYPE_LINK = 64
private const val READ_WRITE = 2
private const val FOLDER_COPY = 8
private const val CASE_SENSITIVE = 1024
private const val MAX_FILE_SIZE = 256L * 1024 * 1024

/** The features of the disk in the terms of VS Code (`FileSystemProviderCapabilities`). */
internal val DISK_CAPABILITIES: Int = READ_WRITE or FOLDER_COPY or (if (OS.CURRENT == OS.Linux) CASE_SENSITIVE else 0)

/** `vscode.workspace.fs` for the files on the disk. */
internal class HostFiles : CallGroup {
  override suspend fun handle(call: HostCall): RpcValue? {
    if (call.proxy != "MainThreadFileSystem") return null
    if (call.method == "\$ensureActivation" || call.method == "\$registerFileSystemProvider" || call.method == "\$unregisterProvider" || call.method == "\$onFileSystemChange") return RpcValue.Undefined
    return withContext(Dispatchers.IO) {
      try {
        answer(call)
      }
      catch (e: IOException) {
        throw ExtensionHostException(e.message ?: e.javaClass.simpleName, errorName(e))
      }
    }
  }

  private fun answer(call: HostCall): RpcValue? {
    val path = pathOf(call.objectAt(0))
    when (call.method) {
      "\$stat" -> return RpcValue.Json(stat(path))
      "\$readdir" -> return RpcValue.Json(Files.list(path).use { files ->
        jsonArray(files.map { file -> JsonArray().apply { add(file.fileName.toString()); add(typeOf(file)) } }.toList())
      })
      "\$readFile" -> {
        if (Files.isDirectory(path)) throw ExtensionHostException("$path is a folder", "EntryIsADirectory")
        if (Files.size(path) > MAX_FILE_SIZE) throw ExtensionHostException("$path is too large", "EntryTooLarge")
        return RpcValue.Buffer(Files.readAllBytes(path))
      }
      "\$writeFile" -> {
        path.parent?.let(Files::createDirectories)
        Files.write(path, call.bytes(1))
      }
      "\$mkdir" -> Files.createDirectories(path)
      "\$rename" -> {
        val target = target(call)
        Files.move(path, target, *options(call.objectAt(2)))
        refresh(target)
      }
      "\$copy" -> {
        val target = target(call)
        if (Files.isDirectory(path)) copyFolder(path, target, options(call.objectAt(2))) else Files.copy(path, target, *options(call.objectAt(2)))
        refresh(target)
      }
      "\$delete" -> if (call.objectAt(1).get("recursive")?.asBoolean == true) NioFiles.deleteRecursively(path) else Files.delete(path)
      else -> return null
    }
    refresh(path)
    return RpcValue.Undefined
  }

  private fun target(call: HostCall): Path = pathOf(call.objectAt(1)).also { it.parent?.let(Files::createDirectories) }

  private fun options(options: JsonObject): Array<StandardCopyOption> =
    if (options.get("overwrite")?.asBoolean == true) arrayOf(StandardCopyOption.REPLACE_EXISTING) else emptyArray()

  private fun copyFolder(source: Path, target: Path, options: Array<StandardCopyOption>) {
    if (target.startsWith(source)) throw ExtensionHostException("Cannot copy $source into itself", "Unknown")
    Files.walk(source).use { files ->
      for (file in files) {
        val copy = target.resolve(source.relativize(file).toString())
        if (Files.isDirectory(file)) Files.createDirectories(copy) else Files.copy(file, copy, *options)
      }
    }
  }

  private fun refresh(path: Path) {
    LocalFileSystem.getInstance().refreshNioFiles(listOf(path), true, false, null)
  }

  private fun stat(path: Path): JsonObject {
    val attributes = Files.readAttributes(path, BasicFileAttributes::class.java)
    return JsonObject().apply {
      add("type", typeOf(path))
      addProperty("ctime", attributes.creationTime().toMillis())
      addProperty("mtime", attributes.lastModifiedTime().toMillis())
      addProperty("size", attributes.size())
    }
  }

  private fun typeOf(path: Path): JsonPrimitive {
    val type = if (Files.isDirectory(path)) TYPE_FOLDER else if (Files.isRegularFile(path)) TYPE_FILE else TYPE_UNKNOWN
    return JsonPrimitive(if (Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS).isSymbolicLink) type or TYPE_LINK else type)
  }

  private fun errorName(error: IOException): String = when (error) {
    is NoSuchFileException -> "EntryNotFound"
    is FileAlreadyExistsException, is DirectoryNotEmptyException -> "EntryExists"
    is NotDirectoryException -> "EntryNotADirectory"
    is AccessDeniedException -> "NoPermissions"
    else -> "Unknown"
  }
}

/** Fails for a URI that is not a file. */
internal fun pathOf(uri: JsonObject): Path {
  val path = uri.string("path")
  if (uri.string("scheme") != "file" || path == null) throw ExtensionHostException("ENOPRO: no file system provider for ${uri.string("scheme")}", "ENOPRO")
  return Path.of(localPath(path))
}

/** The path in a URI of a Windows file starts with `/`, for example `/C:/project`. */
internal fun localPath(uriPath: String): String = if (uriPath.length > 2 && uriPath[2] == ':') uriPath.drop(1) else uriPath
