package dev.cobalt.vscode.ui

import com.intellij.openapi.fileEditor.FileEditor
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerKeys
import com.intellij.openapi.fileEditor.FileEditorPolicy
import com.intellij.openapi.fileEditor.FileEditorProvider
import com.intellij.openapi.fileEditor.FileEditorState
import com.intellij.openapi.fileTypes.PlainTextFileType
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.UserDataHolderBase
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.LightVirtualFile
import com.intellij.util.concurrency.annotations.RequiresEdt
import java.beans.PropertyChangeListener
import javax.swing.JComponent

/** An editor tab with a page of an extension. The IDE does not open it again after a restart, because the extension owns the content. */
internal class WebviewPanelFile(val page: WebviewPage, @Volatile private var title: String, val listener: Listener) : LightVirtualFile("webview", PlainTextFileType.INSTANCE, "") {
  internal interface Listener {
    fun stateChanged(isActive: Boolean, isVisible: Boolean)
    fun closed()
  }

  init {
    isWritable = false
    putUserData(FileEditorManagerKeys.FORBID_TAB_SPLIT, true)
  }

  override fun getPresentableName(): String = title

  @RequiresEdt
  fun open(project: Project, requestsFocus: Boolean) {
    FileEditorManager.getInstance(project).openFile(this, requestsFocus)
  }

  @RequiresEdt
  fun close(project: Project) {
    if (project.isDisposed) listener.closed() else FileEditorManager.getInstance(project).closeFile(this)
  }

  @RequiresEdt
  fun changeTitle(project: Project, newTitle: String) {
    title = newTitle
    FileEditorManager.getInstance(project).updateFilePresentation(this)
  }
}

internal class WebviewPanelEditorProvider : FileEditorProvider, DumbAware {
  override fun accept(project: Project, file: VirtualFile): Boolean = file is WebviewPanelFile
  override fun acceptRequiresReadAction(): Boolean = false
  override fun createEditor(project: Project, file: VirtualFile): FileEditor = WebviewPanelEditor(file as WebviewPanelFile)
  override fun getEditorTypeId(): String = "cobalt-vscode-webview"
  override fun getPolicy(): FileEditorPolicy = FileEditorPolicy.HIDE_DEFAULT_EDITOR
}

private class WebviewPanelEditor(private val panelFile: WebviewPanelFile) : UserDataHolderBase(), FileEditor {
  override fun getComponent(): JComponent = panelFile.page
  override fun getPreferredFocusedComponent(): JComponent = panelFile.page
  override fun getName(): String = panelFile.presentableName
  override fun getFile(): VirtualFile = panelFile
  override fun setState(state: FileEditorState) {}
  override fun isModified(): Boolean = false
  override fun isValid(): Boolean = true
  override fun selectNotify() = panelFile.listener.stateChanged(isActive = true, isVisible = true)
  override fun deselectNotify() = panelFile.listener.stateChanged(isActive = false, isVisible = false)
  override fun addPropertyChangeListener(listener: PropertyChangeListener) {}
  override fun removePropertyChangeListener(listener: PropertyChangeListener) {}

  /** The IDE closes the editor also when the tab moves to another window. Then the page must stay. */
  override fun dispose() {
    if (panelFile.getUserData(FileEditorManagerKeys.CLOSING_TO_REOPEN) != true) panelFile.listener.closed()
  }
}
