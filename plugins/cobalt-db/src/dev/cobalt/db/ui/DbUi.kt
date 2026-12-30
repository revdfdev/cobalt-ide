package dev.cobalt.db.ui

import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionToolbar
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CustomShortcutSet
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.editor.highlighter.EditorHighlighterFactory
import com.intellij.openapi.fileTypes.PlainTextFileType
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.openapi.util.text.StringUtil
import com.intellij.testFramework.LightVirtualFile
import com.intellij.ui.EditorTextField
import com.intellij.ui.components.JBPanel
import com.intellij.util.ui.JBUI
import dev.cobalt.db.CobaltDbBundle
import java.awt.BorderLayout
import java.net.SocketTimeoutException
import java.net.http.HttpConnectTimeoutException
import java.net.http.HttpTimeoutException
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.KeyStroke

internal class DbAction(
  textKey: String,
  icon: Icon?,
  private val isEnabled: () -> Boolean = { true },
  private val isVisible: () -> Boolean = { true },
  private val run: () -> Unit,
) : DumbAwareAction(CobaltDbBundle.message(textKey), null, icon) {
  override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT

  override fun update(e: AnActionEvent) {
    e.presentation.isVisible = isVisible()
    e.presentation.isEnabled = isEnabled()
  }

  override fun actionPerformed(e: AnActionEvent) = run()
}

internal fun createToolbar(place: String, target: JComponent, actions: List<AnAction>): ActionToolbar =
  ActionManager.getInstance().createActionToolbar(place, DefaultActionGroup(actions), true).apply { targetComponent = target }

internal fun borderPanel(north: JComponent? = null, center: JComponent? = null, south: JComponent? = null): JBPanel<*> =
  JBPanel<JBPanel<*>>(BorderLayout()).apply {
    north?.let { add(it, BorderLayout.NORTH) }
    center?.let { add(it, BorderLayout.CENTER) }
    south?.let { add(it, BorderLayout.SOUTH) }
  }

/** Runs [compute] on a background thread and then one of the callbacks on the EDT, also while a dialog of [component] is open. */
internal fun <T> runInBackground(component: JComponent, onError: (String) -> Unit, compute: () -> T, onDone: (T) -> Unit) {
  val application = ApplicationManager.getApplication()
  val modality = ModalityState.stateForComponent(component)
  application.executeOnPooledThread {
    val result = runCatching(compute)
    application.invokeLater({ result.fold(onDone) { onError(errorText(it)) } }, modality)
  }
}

private fun errorText(error: Throwable): String = when {
  error is HttpConnectTimeoutException -> error.message ?: error.javaClass.simpleName
  error is HttpTimeoutException -> CobaltDbBundle.message("db.query.timeout")
  error is SocketTimeoutException && error.message?.contains("connect", ignoreCase = true) != true -> CobaltDbBundle.message("db.query.timeout")
  else -> error.message ?: error.javaClass.simpleName
}

/**
 * A code editor. The highlighting comes from the file type of [extension].
 * With a [parent], the field keeps its editor until the parent is disposed. Without one, the editor lives while the field is in a window.
 * Give a parent to a field that starts in a hidden tab. A field of one line must have no parent, because it would lose its border.
 */
internal fun createCodeField(
  project: Project,
  text: String,
  extension: String,
  parent: Disposable? = null,
  isViewer: Boolean = false,
  isOneLine: Boolean = false,
): EditorTextField {
  val document = EditorFactory.getInstance().createDocument(StringUtil.convertLineSeparators(text))
  val field = EditorTextField(document, project, PlainTextFileType.INSTANCE, isViewer, isOneLine)
  field.setFontInheritedFromLAF(false)
  field.addSettingsProvider { editor ->
    editor.highlighter = EditorHighlighterFactory.getInstance().createEditorHighlighter(project, LightVirtualFile("query.$extension"))
    if (!isOneLine) {
      editor.settings.isLineNumbersShown = true
      editor.settings.isFoldingOutlineShown = false
      editor.setVerticalScrollbarVisible(true)
      editor.setHorizontalScrollbarVisible(true)
      editor.setBorder(JBUI.Borders.empty())
    }
  }
  if (parent != null) {
    field.setDisposedWith(parent)
    // Otherwise the first paint creates the editor, and the platform forbids locks during a paint.
    field.getEditor(true)
  }
  return field
}

internal fun JComponent.onKey(keyStroke: String, action: () -> Unit) {
  DumbAwareAction.create { action() }.registerCustomShortcutSet(CustomShortcutSet(KeyStroke.getKeyStroke(keyStroke)), this)
}

/** Edits a text. [save] runs on a background thread, and the dialog stays open with the message if it fails. */
internal class TextDialog(
  project: Project,
  title: String,
  text: String,
  extension: String,
  okKey: String,
  private val save: (String) -> Unit = {},
) : DialogWrapper(project) {
  private val editorField = createCodeField(project, text, extension)

  val text: String
    get() = editorField.text

  init {
    this.title = title
    setOKButtonText(CobaltDbBundle.message(okKey))
    init()
  }

  override fun createCenterPanel(): JComponent = editorField.apply { preferredSize = JBUI.size(720, 480) }

  override fun getPreferredFocusedComponent(): JComponent = editorField

  override fun getDimensionServiceKey(): String = "CobaltDb.Text"

  override fun doOKAction() {
    val text = editorField.text
    isOKActionEnabled = false
    setErrorText(null)
    runInBackground(editorField, onError = {
      isOKActionEnabled = true
      setErrorText(it)
    }, compute = { save(text) }) { close(OK_EXIT_CODE) }
  }
}
