package dev.cobalt.db.ui

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.ui.ValidationInfo
import com.intellij.ui.components.JBCheckBox
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPasswordField
import com.intellij.ui.components.JBTextField
import com.intellij.util.ui.JBUI
import dev.cobalt.db.CobaltDbBundle
import dev.cobalt.db.model.DbConnectionConfig
import dev.cobalt.db.model.DbKind
import dev.cobalt.db.model.MongoAuthMechanism
import java.awt.BorderLayout
import java.awt.GridBagConstraints
import java.awt.GridBagLayout
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel

class DbConnectionDialog(
  project: Project,
  existing: DbConnectionConfig? = null,
  existingPassword: String = "",
) : DialogWrapper(project) {
  private val id = existing?.id.orEmpty()
  private val nameField = JBTextField(existing?.name.orEmpty(), 26)
  private val kindBox = ComboBox(DbKind.entries.toTypedArray()).apply {
    selectedItem = existing?.kind ?: DbKind.POSTGRES
  }
  private val hostField = JBTextField(existing?.host ?: "127.0.0.1", 26)
  private val portField = JBTextField((existing?.port ?: DbKind.POSTGRES.defaultPort).toString(), 8)
  private val databaseField = JBTextField(existing?.database ?: DbKind.POSTGRES.defaultDatabase, 26)
  private val authSourceField = JBTextField(existing?.authSource.orEmpty(), 26)
  private val authMechanismBox = ComboBox(MongoAuthMechanism.entries.toTypedArray()).apply {
    selectedItem = existing?.authMechanism ?: MongoAuthMechanism.DEFAULT
  }
  private val uriField = JBTextField("", 20)
  private val usernameField = JBTextField(existing?.username.orEmpty(), 26)
  private val passwordField = JBPasswordField().apply { text = existingPassword }
  private val fileField = JBTextField(existing?.filePath.orEmpty(), 26)
  private val tlsBox = JBCheckBox(CobaltDbBundle.message("db.dialog.tls"), existing?.useTls ?: false)

  private val hostRowComponents = mutableListOf<JComponent>()
  private val mongoRowComponents = mutableListOf<JComponent>()
  private val fileRowComponents = mutableListOf<JComponent>()

  init {
    title = if (existing == null) {
      CobaltDbBundle.message("db.dialog.title.add")
    } else {
      CobaltDbBundle.message("db.dialog.title.edit")
    }
    kindBox.addActionListener {
      val kind = kindBox.selectedItem as? DbKind ?: return@addActionListener
      if (existing == null && kind != DbKind.SQLITE) {
        portField.text = kind.defaultPort.toString()
        databaseField.text = kind.defaultDatabase
      }
      updateFieldVisibility()
    }
    init()
    updateFieldVisibility()
  }

  override fun createCenterPanel(): JComponent {
    val panel = JPanel(GridBagLayout())
    panel.border = JBUI.Borders.empty(8)
    var row = 0

    fun addRow(labelKey: String, field: JComponent, bucket: MutableList<JComponent>? = null) {
      val lbl = JBLabel(CobaltDbBundle.message(labelKey))
      val lc = GridBagConstraints().apply {
        gridx = 0; gridy = row; anchor = GridBagConstraints.WEST
        insets = JBUI.insets(4, 0, 4, 8)
      }
      val fc = GridBagConstraints().apply {
        gridx = 1; gridy = row; fill = GridBagConstraints.HORIZONTAL; weightx = 1.0
        insets = JBUI.insets(4, 0)
      }
      panel.add(lbl, lc)
      panel.add(field, fc)
      bucket?.add(lbl)
      bucket?.add(field)
      row++
    }

    addRow("db.dialog.name", nameField)
    addRow("db.dialog.kind", kindBox)
    val uriRow = JPanel(BorderLayout(4, 0)).apply {
      add(uriField, BorderLayout.CENTER)
      add(JButton(CobaltDbBundle.message("db.dialog.uri.apply")).apply { addActionListener { applyUri() } }, BorderLayout.EAST)
    }
    addRow("db.dialog.uri", uriRow, hostRowComponents)
    addRow("db.dialog.file", fileField, fileRowComponents)
    addRow("db.dialog.host", hostField, hostRowComponents)
    addRow("db.dialog.port", portField, hostRowComponents)
    addRow("db.dialog.database", databaseField, hostRowComponents)
    addRow("db.dialog.auth.source", authSourceField, mongoRowComponents)
    addRow("db.dialog.auth.mechanism", authMechanismBox, mongoRowComponents)
    addRow("db.dialog.username", usernameField, hostRowComponents)
    addRow("db.dialog.password", passwordField, hostRowComponents)

    val tc = GridBagConstraints().apply {
      gridx = 1; gridy = row; anchor = GridBagConstraints.WEST; insets = JBUI.insets(4, 0)
    }
    panel.add(tlsBox, tc)
    hostRowComponents.add(tlsBox)
    return panel
  }

  private fun updateFieldVisibility() {
    val kind = kindBox.selectedItem as? DbKind
    val isSqlite = kind == DbKind.SQLITE
    val isMongo = kind == DbKind.MONGODB
    fileRowComponents.forEach { it.isVisible = isSqlite }
    hostRowComponents.forEach { it.isVisible = !isSqlite }
    mongoRowComponents.forEach { it.isVisible = isMongo }
    if (isShowing) pack()
  }

  private fun applyUri() {
    val raw = uriField.text.trim()
    if (raw.isEmpty()) return
    if (isMongoSrvUri()) {
      initValidation()
      return
    }
    val uri = runCatching { URI(raw) }.getOrNull() ?: return
    val kind = when (uri.scheme?.lowercase()) {
      "mongodb" -> DbKind.MONGODB
      "postgres", "postgresql" -> DbKind.POSTGRES
      "mysql" -> DbKind.MYSQL
      "redis", "rediss" -> DbKind.REDIS
      "clickhouse", "clickhouses" -> DbKind.CLICKHOUSE
      "cql", "scylla" -> DbKind.SCYLLA
      else -> kindBox.selectedItem as? DbKind ?: return
    }
    kindBox.selectedItem = kind
    uri.host?.let { hostField.text = it }
    portField.text = (if (uri.port > 0) uri.port else kind.defaultPort).toString()
    val dbPath = uri.path?.trimStart('/').orEmpty()
    if (dbPath.isNotEmpty()) databaseField.text = dbPath
    uri.rawUserInfo?.let { info ->
      val idx = info.indexOf(':')
      if (idx >= 0) {
        usernameField.text = urlDecode(info.substring(0, idx))
        passwordField.text = urlDecode(info.substring(idx + 1))
      } else {
        usernameField.text = urlDecode(info)
      }
    }
    val params = uri.rawQuery.orEmpty().split('&').mapNotNull { pair ->
      val eq = pair.indexOf('=')
      if (eq <= 0) null else urlDecode(pair.substring(0, eq)).lowercase() to urlDecode(pair.substring(eq + 1))
    }.toMap()
    params["authsource"]?.let { authSourceField.text = it }
    params["authmechanism"]?.uppercase()?.let { mech ->
      authMechanismBox.selectedItem = when (mech) {
        "SCRAM-SHA-256" -> MongoAuthMechanism.SCRAM_SHA_256
        "SCRAM-SHA-1" -> MongoAuthMechanism.SCRAM_SHA_1
        else -> MongoAuthMechanism.DEFAULT
      }
    }
    if (uri.scheme.equals("rediss", ignoreCase = true) ||
      uri.scheme.equals("clickhouses", ignoreCase = true) ||
      params["tls"].equals("true", ignoreCase = true) ||
      params["ssl"].equals("true", ignoreCase = true) ||
      params["sslmode"] in setOf("require", "verify-ca", "verify-full")
    ) {
      tlsBox.isSelected = true
    }
    uriField.text = ""
  }

  /** Such an address names a DNS record and not a server. The client cannot look up that record. */
  private fun isMongoSrvUri(): Boolean = uriField.text.trim().startsWith("mongodb+srv:", ignoreCase = true)

  private fun urlDecode(value: String): String =
    runCatching { URLDecoder.decode(value, StandardCharsets.UTF_8) }.getOrDefault(value)

  override fun doValidate(): ValidationInfo? {
    if (isMongoSrvUri()) {
      return ValidationInfo(CobaltDbBundle.message("db.dialog.error.mongo.srv"), uriField)
    }
    if (nameField.text.isBlank()) {
      return ValidationInfo(CobaltDbBundle.message("db.dialog.error.name"), nameField)
    }
    val kind = kindBox.selectedItem as? DbKind ?: DbKind.POSTGRES
    if (kind == DbKind.SQLITE) {
      if (fileField.text.isBlank()) {
        return ValidationInfo(CobaltDbBundle.message("db.dialog.error.file"), fileField)
      }
    } else {
      if (hostField.text.isBlank()) {
        return ValidationInfo(CobaltDbBundle.message("db.dialog.error.host"), hostField)
      }
      val port = portField.text.trim().toIntOrNull()
      if (port == null || port !in 1..65535) {
        return ValidationInfo(CobaltDbBundle.message("db.dialog.error.port"), portField)
      }
    }
    return null
  }

  fun toConfig(): DbConnectionConfig {
    val kind = kindBox.selectedItem as? DbKind ?: DbKind.POSTGRES
    return DbConnectionConfig(
      id = id,
      name = nameField.text.trim(),
      kind = kind,
      host = hostField.text.trim(),
      port = portField.text.trim().toIntOrNull() ?: kind.defaultPort,
      database = databaseField.text.trim(),
      authSource = authSourceField.text.trim(),
      authMechanism = authMechanismBox.selectedItem as? MongoAuthMechanism ?: MongoAuthMechanism.DEFAULT,
      username = usernameField.text.trim(),
      filePath = fileField.text.trim(),
      useTls = tlsBox.isSelected,
    )
  }

  fun password(): String = String(passwordField.password)
}
