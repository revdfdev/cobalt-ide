package dev.cobalt.db.ui

import com.intellij.icons.AllIcons
import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorPolicy
import com.intellij.openapi.fileEditor.FileEditorProvider
import com.intellij.openapi.fileEditor.FileEditorState
import com.intellij.openapi.fileTypes.ex.FakeFileType
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.LightVirtualFile
import dev.cobalt.db.CobaltDbBundle
import dev.cobalt.db.client.clientFor
import dev.cobalt.db.model.DbConnectionConfig
import dev.cobalt.db.model.DbKind
import dev.cobalt.db.store.DbConnectionStore
import java.beans.PropertyChangeListener
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.Icon
import javax.swing.JComponent

/** The content of one tab in the main editor area. A tab always keeps its connection and its database. */
internal sealed interface DbTab {
  val connection: DbConnectionConfig

  data class Console(override val connection: DbConnectionConfig, val number: Int, val text: String, val runNow: Boolean) : DbTab
  data class Table(override val connection: DbConnectionConfig, val item: String) : DbTab
  data class Collection(override val connection: DbConnectionConfig, val name: String) : DbTab
  data class Shell(override val connection: DbConnectionConfig) : DbTab
}

private val consoleNumber = AtomicInteger()

internal fun openConsole(project: Project, connection: DbConnectionConfig, text: String, runNow: Boolean = false) =
  open(project, DbTab.Console(connection, consoleNumber.incrementAndGet(), text, runNow))

internal fun openShell(project: Project, connection: DbConnectionConfig) = open(project, DbTab.Shell(connection))

/** [component] is the component that the user clicked. */
internal fun openItem(project: Project, component: JComponent, connection: DbConnectionConfig, item: String) {
  when (connection.kind) {
    DbKind.MONGODB -> open(project, DbTab.Collection(connection, item))
    DbKind.SQLITE, DbKind.POSTGRES, DbKind.MYSQL, DbKind.CLICKHOUSE -> open(project, DbTab.Table(connection, item))
    DbKind.REDIS, DbKind.SCYLLA, DbKind.TYPESENSE, DbKind.ELASTICSEARCH -> {
      val client = clientFor(connection.kind)
      fun show(query: String) = openConsole(project, connection, query, runNow = true)
      // After an error, the default query shows the message of the server in the console.
      runInBackground(component, { show(client.defaultQueryForItem(connection, item)) }, {
        val store = DbConnectionStore.getInstance()
        client.openQueryForItem(store.refresh(connection) ?: connection, store.getPassword(connection.id), item)
      }, ::show)
    }
  }
}

private fun open(project: Project, tab: DbTab) {
  val manager = FileEditorManager.getInstance(project)
  val openFile = manager.openFiles.firstOrNull { it is DbTabFile && it.tab == tab }
  manager.openFile(openFile ?: DbTabFile(tab), true)
}

private class DbTabFile(val tab: DbTab) : LightVirtualFile(titleOf(tab), DbTabFileType(iconOf(tab)), "")

private class DbTabFileType(private val icon: Icon) : FakeFileType() {
  override fun getName(): String = "Cobalt DB"
  override fun getDescription(): String = CobaltDbBundle.message("db.notification.title")
  override fun getIcon(): Icon = icon
  override fun isMyFileType(file: VirtualFile): Boolean = false
}

private fun titleOf(tab: DbTab): String {
  val location = tab.connection.database.ifBlank { tab.connection.name }
  return when (tab) {
    is DbTab.Console -> CobaltDbBundle.message("db.tab.console", tab.number, location)
    is DbTab.Table -> CobaltDbBundle.message("db.tab.item", tab.item, location)
    is DbTab.Collection -> CobaltDbBundle.message("db.tab.item", tab.name, location)
    is DbTab.Shell -> CobaltDbBundle.message("db.tab.shell", shellName(tab.connection.kind), location)
  }
}

private fun iconOf(tab: DbTab): Icon = when (tab) {
  is DbTab.Console -> AllIcons.Debugger.Console
  is DbTab.Shell -> AllIcons.Debugger.Console
  is DbTab.Table, is DbTab.Collection -> AllIcons.Nodes.DataTables
}

internal class DbTabEditorProvider : FileEditorProvider, DumbAware {
  override fun accept(project: Project, file: VirtualFile): Boolean = file is DbTabFile
  override fun createEditor(project: Project, file: VirtualFile): FileEditor = DbTabEditor(project, file as DbTabFile)
  override fun getEditorTypeId(): String = "cobalt-db"
  override fun getPolicy(): FileEditorPolicy = FileEditorPolicy.HIDE_DEFAULT_EDITOR
}

private class DbTabEditor(project: Project, private val tabFile: DbTabFile) : UserDataHolderBase(), FileEditor {
  private val panel: JComponent = when (val tab = tabFile.tab) {
    is DbTab.Console -> QueryConsolePanel(project, tab, this)
    is DbTab.Table -> TablePanel(project, tab, this)
    is DbTab.Collection -> MongoCollectionPanel(project, tab, this)
    is DbTab.Shell -> DbShellPanel(project, tab.connection, this).also { it.start() }
  }

  override fun getComponent(): JComponent = panel
  override fun getPreferredFocusedComponent(): JComponent = panel
  override fun getName(): String = CobaltDbBundle.message("db.notification.title")
  override fun getFile(): VirtualFile = tabFile
  override fun setState(state: FileEditorState) = Unit
  override fun isModified(): Boolean = false
  override fun isValid(): Boolean = true
  override fun addPropertyChangeListener(listener: PropertyChangeListener) = Unit
  override fun removePropertyChangeListener(listener: PropertyChangeListener) = Unit
  override fun dispose() = Unit
}
