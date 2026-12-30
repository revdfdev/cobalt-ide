package dev.cobalt.db.ui

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.execution.util.ExecUtil
import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.SystemInfo
import com.intellij.terminal.ui.TerminalWidget
import com.intellij.ui.JBSplitter
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBPanelWithEmptyText
import com.intellij.util.ui.JBUI
import dev.cobalt.db.CobaltDbBundle
import dev.cobalt.db.client.requireCleartextAllowed
import dev.cobalt.db.model.DbConnectionConfig
import dev.cobalt.db.model.DbKind
import dev.cobalt.db.store.DbConnectionStore
import org.jetbrains.plugins.terminal.LocalTerminalDirectRunner
import org.jetbrains.plugins.terminal.ShellStartupOptions
import org.jetbrains.plugins.terminal.shellStartupOptions
import java.awt.BorderLayout
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.JComponent

/**
 * The script has no secret, because other users of the computer can see the arguments of a process.
 * It removes the password from the environment, so a program that starts from the shell does not get it.
 */
private const val MONGO_START_SCRIPT =
  "{ const { COBALT_DB_URI: uri, COBALT_DB_USER: user, COBALT_DB_PASSWORD: password } = process.env; " +
  "delete process.env.COBALT_DB_PASSWORD; db = user ? connect(uri, user, password) : connect(uri); } void 0"

private val CERTIFICATE_FILES = listOf(
  "/etc/ssl/certs/ca-certificates.crt",
  "/etc/pki/tls/certs/ca-bundle.crt",
  "/etc/ssl/ca-bundle.pem",
  "/etc/ssl/cert.pem",
)

/** The command line client of the product, or an empty text if Cobalt does not start one. */
internal fun shellName(kind: DbKind): String = when (kind) {
  DbKind.MONGODB -> "mongosh"
  DbKind.POSTGRES -> "psql"
  DbKind.MYSQL -> "mysql"
  DbKind.SQLITE -> "sqlite3"
  DbKind.REDIS -> "redis-cli"
  DbKind.CLICKHOUSE -> "clickhouse-client"
  DbKind.SCYLLA -> "cqlsh"
  DbKind.TYPESENSE, DbKind.ELASTICSEARCH -> ""
}

internal fun hasShell(kind: DbKind): Boolean = shellName(kind).isNotEmpty()

/** Runs the command line client of the database in a terminal, connected to the database of [connection]. */
internal class DbShellPanel(
  private val project: Project,
  private val connection: DbConnectionConfig,
  private val parent: Disposable,
) : JBPanelWithEmptyText(BorderLayout()) {
  private var widget: TerminalWidget? = null
  private var isStarting = false

  fun start() {
    if (widget != null || isStarting) return
    isStarting = true
    withEmptyText(CobaltDbBundle.message("db.shell.starting"))
    runInBackground(this, ::showProblem, ::createOptions) { options ->
      if (Disposer.isDisposed(parent)) return@runInBackground
      val terminal = LocalTerminalDirectRunner.createTerminalRunner(project).startShellTerminalWidget(parent, options, true)
      terminal.addTerminationCallback({ runInBackground(this, {}, {}) { remove(terminal) } }, parent)
      widget = terminal
      isStarting = false
      add(terminal.component, BorderLayout.CENTER)
      revalidate()
      terminal.requestFocus()
    }
  }

  private fun remove(terminal: TerminalWidget) {
    if (widget !== terminal) return
    widget = null
    remove(terminal.component)
    Disposer.dispose(terminal)
    showProblem(CobaltDbBundle.message("db.shell.ended"))
    revalidate()
    repaint()
  }

  private fun showProblem(message: String) {
    isStarting = false
    emptyText.clear()
    emptyText.appendLine(message)
    emptyText.appendLine(CobaltDbBundle.message("db.shell.restart"), SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES) { start() }
  }

  private fun createOptions(): ShellStartupOptions {
    val name = shellName(connection.kind)
    val executable = PathEnvironmentVariableUtil.findFirst(name) ?: error(CobaltDbBundle.message("db.shell.missing", name))
    val store = DbConnectionStore.getInstance()
    val config = store.refresh(connection) ?: error(CobaltDbBundle.message("db.toolwindow.connection.deleted"))
    val password = store.getPassword(config.id)
    val shell = when (config.kind) {
      DbKind.MONGODB -> ShellCommand(listOf("--nodb", "--quiet", "--shell", "--eval", MONGO_START_SCRIPT), mongoEnvironment(config, password))
      DbKind.POSTGRES -> ShellCommand(emptyList(), postgresEnvironment(config, password))
      DbKind.MYSQL -> mysqlCommand(config, password, executable)
      DbKind.SQLITE -> ShellCommand(listOf(config.filePath))
      DbKind.REDIS -> redisCommand(config, password)
      DbKind.CLICKHOUSE -> clickHouseCommand(config, password)
      DbKind.SCYLLA -> cqlCommand(config)
      DbKind.TYPESENSE, DbKind.ELASTICSEARCH -> error("${config.kind} has no shell")
    }
    val command = listOf(executable.toString()) + shell.arguments
    return shellStartupOptions(project.basePath ?: System.getProperty("user.home")) {
      if (shell.passwordVariable.isEmpty()) {
        it.shellCommand(command)
        it.envVariables(shell.environment)
      }
      else {
        // The log of the terminal hides only some names of variables. "PASSWORD" is one of them, and the names of these clients are not.
        val script = "export ${shell.passwordVariable}=\"\$COBALT_DB_PASSWORD\"; unset COBALT_DB_PASSWORD; exec \"\$0\" \"\$@\""
        it.shellCommand(listOf("/bin/sh", "-c", script) + command)
        it.envVariables(shell.environment + ("COBALT_DB_PASSWORD" to password))
      }
    }
  }

  /** The client reads the password from [passwordVariable]. If it is empty, the client needs no password, or it asks for one. */
  private class ShellCommand(
    val arguments: List<String>,
    val environment: Map<String, String> = emptyMap(),
    val passwordVariable: String = "",
  )

  private fun mysqlCommand(config: DbConnectionConfig, password: String, executable: Path): ShellCommand {
    val arguments = mutableListOf("--protocol=tcp", "--host=${config.host}", "--port=${config.port}", "--user=${config.username}")
    if (config.database.isNotBlank()) arguments.add("--database=${config.database}")
    if (config.useTls) {
      arguments.add("--ssl-ca=${systemCertificates()}")
      // Many Linux distributions install the client of MariaDB with the name "mysql".
      arguments.add(if (isMariaDb(executable)) "--ssl-verify-server-cert" else "--ssl-mode=VERIFY_IDENTITY")
    }
    if (password.isEmpty()) return ShellCommand(arguments)
    if (SystemInfo.isWindows) return ShellCommand(arguments + "--password")
    return ShellCommand(arguments, passwordVariable = "MYSQL_PWD")
  }

  private fun isMariaDb(executable: Path): Boolean =
    ExecUtil.execAndGetOutput(GeneralCommandLine(executable.toString(), "--version"), 5_000).stdout.contains("MariaDB", ignoreCase = true)

  private fun redisCommand(config: DbConnectionConfig, password: String): ShellCommand {
    val arguments = mutableListOf("-h", config.host, "-p", config.port.toString())
    if (config.username.isNotBlank()) arguments.addAll(listOf("--user", config.username))
    if (config.database.isNotBlank()) arguments.addAll(listOf("-n", config.database))
    if (config.useTls) arguments.addAll(listOf("--tls", "--sni", config.host))
    if (password.isEmpty()) return ShellCommand(arguments)
    requireCleartextAllowed("Redis", config.useTls, config.host)
    if (SystemInfo.isWindows) return ShellCommand(arguments + "--askpass")
    return ShellCommand(arguments, passwordVariable = "REDISCLI_AUTH")
  }

  /** The connection has the port of the HTTP interface, but this client uses the native one. Cobalt expects its default port. */
  private fun clickHouseCommand(config: DbConnectionConfig, password: String): ShellCommand {
    if (password.isNotEmpty()) requireCleartextAllowed("ClickHouse", config.useTls, config.host)
    val arguments = mutableListOf("--host", config.host, "--port", if (config.useTls) "9440" else "9000")
    if (config.useTls) arguments.add("--secure")
    if (config.username.isNotBlank()) arguments.addAll(listOf("--user", config.username))
    if (config.database.isNotBlank()) arguments.addAll(listOf("--database", config.database))
    return ShellCommand(arguments, if (password.isEmpty()) emptyMap() else mapOf("CLICKHOUSE_PASSWORD" to password))
  }

  /** `cqlsh` takes a password only from its arguments or from a file. Other users can see the arguments, so it asks for the password. */
  private fun cqlCommand(config: DbConnectionConfig): ShellCommand {
    if (config.username.isNotBlank()) requireCleartextAllowed("Cassandra", config.useTls, config.host)
    val arguments = mutableListOf(config.host, config.port.toString())
    if (config.username.isNotBlank()) arguments.addAll(listOf("-u", config.username))
    if (config.database.isNotBlank()) arguments.addAll(listOf("-k", config.database))
    if (!config.useTls) return ShellCommand(arguments)
    return ShellCommand(arguments + "--ssl", mapOf("SSL_CERTFILE" to systemCertificates()))
  }

  /** The file with the certificate authorities that the operating system trusts. */
  private fun systemCertificates(): String =
    CERTIFICATE_FILES.firstOrNull { Files.isRegularFile(Path.of(it)) } ?: error(CobaltDbBundle.message("db.shell.certificates"))

  private fun mongoEnvironment(config: DbConnectionConfig, password: String): Map<String, String> {
    fun encode(text: String) = URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20")
    val parameters = buildList {
      if (!config.useSrv) add("directConnection=true")
      if (config.useTls) add("tls=true")
      // With "mongodb+srv", DNS can give the authentication database.
      val authSource = config.authSource.ifBlank { if (config.useSrv) "" else "admin" }
      if (config.username.isNotBlank() && authSource.isNotEmpty()) add("authSource=${encode(authSource)}")
    }
    val host = if (':' in config.host) "[${config.host}]" else config.host
    val server = if (config.useSrv) "mongodb+srv://$host" else "mongodb://$host:${config.port}"
    val uri = "$server/${encode(config.database.ifBlank { "admin" })}?${parameters.joinToString("&")}"
    if (config.username.isBlank()) return mapOf("COBALT_DB_URI" to uri)
    return mapOf("COBALT_DB_URI" to uri, "COBALT_DB_USER" to config.username, "COBALT_DB_PASSWORD" to password)
  }

  private fun postgresEnvironment(config: DbConnectionConfig, password: String): Map<String, String> {
    val environment = linkedMapOf(
      "PGHOST" to config.host,
      "PGPORT" to config.port.toString(),
      "PGDATABASE" to config.database.ifBlank { "postgres" },
      "PGUSER" to config.username,
      "PGPASSWORD" to password,
      "PGSSLMODE" to if (config.useTls) "verify-full" else "prefer",
    )
    if (config.useTls) environment["PGSSLROOTCERT"] = "system"
    val isCleartextAllowed = runCatching { requireCleartextAllowed("PostgreSQL", config.useTls, config.host) }.isSuccess
    if (!isCleartextAllowed) environment["PGREQUIREAUTH"] = "!password"
    return environment
  }
}

/** Adds a bar below [content] that opens the shell, as in Compass. */
internal fun withShell(project: Project, connection: DbConnectionConfig, parent: Disposable, content: JComponent): JComponent {
  if (!hasShell(connection.kind)) return content
  val shell = DbShellPanel(project, connection, parent).apply { isVisible = false }
  val splitter = JBSplitter(true, 0.62f).apply {
    firstComponent = content
    secondComponent = shell
  }
  val link = ActionLink(CobaltDbBundle.message("db.shell.toggle", shellName(connection.kind))) {
    shell.isVisible = !shell.isVisible
    if (shell.isVisible) shell.start()
    splitter.revalidate()
  }
  link.icon = AllIcons.Debugger.Console
  link.border = JBUI.Borders.empty(4, 8)
  return borderPanel(center = splitter, south = borderPanel().apply { add(link, BorderLayout.WEST) })
}
