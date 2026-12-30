package dev.cobalt.db.ui

import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanel
import com.intellij.util.ui.JBUI
import dev.cobalt.db.CobaltDbBundle
import dev.cobalt.db.client.clientFor
import java.awt.BorderLayout
import java.awt.GridBagConstraints
import java.awt.GridBagLayout

/** The rows of one table, with a `WHERE` and an `ORDER BY` field above them. */
internal class TablePanel(project: Project, tab: DbTab.Table, parent: Disposable) : JBPanel<TablePanel>(BorderLayout()) {
  private val selectQuery = clientFor(tab.connection.kind).defaultQueryForItem(tab.connection, tab.item).trimEnd(';')
  private val whereField = createCodeField(project, "", "sql", isOneLine = true)
  private val orderField = createCodeField(project, "", "sql", isOneLine = true)
  private val results = QueryResultPanel(project, tab.connection, parent, recordHistory = false, item = tab.item)

  init {
    whereField.setPlaceholder(CobaltDbBundle.message("db.table.where.example"))
    orderField.setPlaceholder(CobaltDbBundle.message("db.table.order.example"))
    listOf(whereField, orderField).forEach { it.onKey("ENTER", ::load) }

    val filterBar = JBPanel<JBPanel<*>>(GridBagLayout()).apply {
      border = JBUI.Borders.empty(6)
      val constraints = GridBagConstraints().apply {
        fill = GridBagConstraints.HORIZONTAL
        insets = JBUI.insets(0, 4)
      }
      for ((label, field) in listOf("WHERE" to whereField, "ORDER BY" to orderField)) {
        add(JBLabel(label), constraints.apply { weightx = 0.0 })
        add(field, constraints.apply { weightx = 1.0 })
      }
      add(locationLabel(tab.connection), constraints.apply { weightx = 0.0 })
    }
    add(withShell(project, tab.connection, parent, borderPanel(north = filterBar, center = results)), BorderLayout.CENTER)
    load()
  }

  private fun load() {
    // Each clause has its own line, so a line comment hides only its clause.
    val where = whereField.text.trim().let { if (it.isEmpty()) "" else "\nWHERE $it" }
    val order = orderField.text.trim().let { if (it.isEmpty()) "" else "\nORDER BY $it" }
    results.run(selectQuery + where + order)
  }
}
