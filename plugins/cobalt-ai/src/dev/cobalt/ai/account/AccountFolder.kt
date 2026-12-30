package dev.cobalt.ai.account

import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import com.google.gson.JsonParser
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.SystemInfo
import com.intellij.util.EnvironmentUtil
import com.intellij.util.concurrency.annotations.RequiresBackgroundThread
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

private val LOG = logger<AiAccounts>()

private const val CLAUDE_CONFIG_DIR = "CLAUDE_CONFIG_DIR"
private const val AGY_FILE_LOGIN = "AGY_CLI_FORCE_FILE_TOKEN_STORAGE"

/** Claude Code creates these folders when it needs them. An account must share them from its first start. */
private val CLAUDE_CHAT_FOLDERS = listOf("projects", "file-history", "plans", "todos", "sessions", "session-env", "shell-snapshots")
private val CLAUDE_SETTINGS = listOf("settings.json", "CLAUDE.md", "keybindings.json", "skills", "commands", "agents", "rules", "plugins")
private const val CLAUDE_HISTORY = "history.jsonl"

/** Holds the login, the settings and the chats of Antigravity. */
private const val GEMINI_FOLDER = ".gemini"
private const val CACHE_FOLDER = ".cache"

/** The Antigravity extension keeps a second login in this folder of [CACHE_FOLDER]. */
private const val GOOGLE_LOGIN_CACHE = "google-vscode-extension"
private val ANTIGRAVITY_LOGIN_FILES = listOf("jetski-standalone-oauth-token", "jetski-standalone-oauth-token-unified")

private val userHome: Path
  get() = Path.of(System.getProperty("user.home"))

internal fun accountsFolder(): Path = userHome.resolve(".cobalt").resolve("accounts")

private fun defaultClaudeFolder(): Path =
  EnvironmentUtil.getValue(CLAUDE_CONFIG_DIR)?.takeIf { it.isNotBlank() }?.let(Path::of) ?: userHome.resolve(".claude")

/**
 * Creates the folder of the account and the links to the shared files. Returns `false` when this computer allows no links.
 * The login of the account stays in this folder, so only the user can read it.
 */
@RequiresBackgroundThread
internal fun AiAccount.prepareFolder(): Boolean {
  Files.createDirectories(folder)
  if (!SystemInfo.isWindows) {
    Files.setPosixFilePermissions(folder, java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"))
  }
  return when (provider) {
    AiProvider.CLAUDE -> linkClaudeFiles(folder)
    AiProvider.ANTIGRAVITY -> linkHome(folder)
  }
}

private fun linkClaudeFiles(folder: Path): Boolean {
  val shared = defaultClaudeFolder()
  for (name in CLAUDE_CHAT_FOLDERS) {
    // A link counts as an existing folder, also when the user moved the chats to another place.
    if (Files.notExists(shared.resolve(name))) Files.createDirectories(shared.resolve(name))
  }
  val names = CLAUDE_CHAT_FOLDERS + CLAUDE_HISTORY + CLAUDE_SETTINGS.filter { Files.exists(shared.resolve(it)) }
  return names.all { link(folder.resolve(it), shared.resolve(it)) }
}

/**
 * The Antigravity extension has no setting for its login folder. It always uses the home folder.
 * So [home] replaces the home folder. Its links let Git and the other tools of the agent find the files of the user.
 */
private fun linkHome(home: Path): Boolean {
  // The extension installs its command line tool here. One copy is enough for all accounts.
  val sharedTool = userHome.resolve(GEMINI_FOLDER).resolve("bin")
  Files.createDirectories(sharedTool)
  Files.createDirectories(home.resolve(GEMINI_FOLDER))
  Files.createDirectories(home.resolve(CACHE_FOLDER))
  return link(home.resolve(GEMINI_FOLDER).resolve("bin"), sharedTool) &&
         linkChildren(home, userHome, setOf(GEMINI_FOLDER, CACHE_FOLDER)) &&
         linkChildren(home.resolve(CACHE_FOLDER), userHome.resolve(CACHE_FOLDER), setOf(GOOGLE_LOGIN_CACHE))
}

private fun linkChildren(folder: Path, shared: Path, privateNames: Set<String>): Boolean {
  if (!Files.isDirectory(shared)) return true
  val names = Files.newDirectoryStream(shared).use { children -> children.map { it.fileName.toString() } }
  return names.filter { it !in privateNames }.all { link(folder.resolve(it), shared.resolve(it)) }
}

private fun link(link: Path, target: Path): Boolean {
  // A tool can replace a link with a file of the account. That file stays.
  if (Files.exists(link, LinkOption.NOFOLLOW_LINKS)) return true
  return try {
    Files.createSymbolicLink(link, target)
    true
  }
  catch (e: java.nio.file.FileAlreadyExistsException) {
    // Another window made the same link at the same time.
    LOG.debug(e)
    true
  }
  catch (e: IOException) {
    LOG.warn("Cannot link $link to $target", e)
    false
  }
  catch (e: UnsupportedOperationException) {
    LOG.warn("Cannot link $link to $target", e)
    false
  }
}

/** The environment variables that make a tool use the account of the window. The map is empty for the default login. */
object AccountEnvironment {
  @RequiresBackgroundThread
  fun forWindow(project: Project, provider: AiProvider): Map<String, String> {
    val account = WindowAccounts.getInstance(project).account(provider) ?: return emptyMap()
    account.prepareFolder()
    val folder = account.folder.toString()
    return when (provider) {
      AiProvider.CLAUDE -> mapOf(CLAUDE_CONFIG_DIR to folder)
      // Without the last variable, `agy` keeps one login for all accounts in the password store of the computer.
      AiProvider.ANTIGRAVITY -> mapOf("HOME" to folder, "USERPROFILE" to folder, AGY_FILE_LOGIN to "true")
    }
  }
}

/** Returns the email address of the Claude login, or `null` when nobody signed in. */
@RequiresBackgroundThread
internal fun claudeEmail(account: AiAccount?): String? {
  val configDir = account?.folder ?: EnvironmentUtil.getValue(CLAUDE_CONFIG_DIR)?.takeIf { it.isNotBlank() }?.let(Path::of) ?: userHome
  val file = configDir.resolve(".claude.json")
  return try {
    val login = (JsonParser.parseString(Files.readString(file)) as? JsonObject)?.get("oauthAccount") as? JsonObject
    login?.get("emailAddress")?.takeIf { it.isJsonPrimitive }?.asString
  }
  catch (e: IOException) {
    LOG.debug(e)
    null
  }
  catch (e: JsonParseException) {
    // Claude Code can write the file at this moment.
    LOG.debug(e)
    null
  }
}

@RequiresBackgroundThread
internal fun isSignedInToAntigravity(account: AiAccount): Boolean =
  ANTIGRAVITY_LOGIN_FILES.any { Files.exists(account.folder.resolve(GEMINI_FOLDER).resolve(it)) }
