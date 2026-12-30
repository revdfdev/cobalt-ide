package dev.cobalt.vscode.ui

import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.ui.ColorUtil
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.UIUtil
import java.awt.Color

/** Returns a style tag with the `--vscode-*` variables of the current IDE theme. The pages of the extensions take their colors from them. */
internal fun webviewThemeStyle(): String {
  val scheme = EditorColorsManager.getInstance().globalScheme
  val background = UIUtil.getPanelBackground()
  val foreground = UIUtil.getLabelForeground()
  val border = JBColor.border()
  val listSelection = UIUtil.getListSelectionBackground(true)
  val listSelectionForeground = UIUtil.getListSelectionForeground(true)
  val field = UIUtil.getTextFieldBackground()
  val fieldForeground = UIUtil.getTextFieldForeground()
  val button = JBUI.CurrentTheme.Button.defaultButtonColorStart()
  val link = JBUI.CurrentTheme.Link.Foreground.ENABLED
  val hover = JBUI.CurrentTheme.ActionButton.hoverBackground()
  val error = NamedColorUtil.getErrorForeground()
  val colors = mapOf(
    "foreground" to foreground,
    "descriptionForeground" to UIUtil.getContextHelpForeground(),
    "disabledForeground" to NamedColorUtil.getInactiveTextColor(),
    "errorForeground" to error,
    "focusBorder" to JBUI.CurrentTheme.Focus.focusColor(),
    "icon-foreground" to foreground,
    "textLink-foreground" to link,
    "textLink-activeForeground" to link,
    "textCodeBlock-background" to scheme.defaultBackground,
    "textPreformat-foreground" to foreground,
    "sideBar-background" to background,
    "sideBar-foreground" to foreground,
    "sideBar-border" to border,
    "panel-background" to background,
    "panel-border" to border,
    "editor-background" to scheme.defaultBackground,
    "editor-foreground" to scheme.defaultForeground,
    "editorWidget-background" to background,
    "editorWidget-foreground" to foreground,
    "editorWidget-border" to border,
    "widget-border" to border,
    "input-background" to field,
    "input-foreground" to fieldForeground,
    "input-border" to border,
    "input-placeholderForeground" to UIUtil.getContextHelpForeground(),
    "inputOption-activeBackground" to listSelection,
    "inputOption-activeForeground" to listSelectionForeground,
    "dropdown-background" to field,
    "dropdown-foreground" to fieldForeground,
    "dropdown-border" to border,
    "button-background" to button,
    "button-foreground" to Color.WHITE,
    "button-hoverBackground" to button,
    "button-secondaryBackground" to hover,
    "button-secondaryForeground" to foreground,
    "badge-background" to button,
    "badge-foreground" to Color.WHITE,
    "progressBar-background" to button,
    "list-activeSelectionBackground" to listSelection,
    "list-activeSelectionForeground" to listSelectionForeground,
    "list-hoverBackground" to hover,
    "menu-background" to background,
    "menu-foreground" to foreground,
    "menu-border" to border,
    "menu-selectionBackground" to listSelection,
    "menu-selectionForeground" to listSelectionForeground,
    "toolbar-hoverBackground" to hover,
    "scrollbarSlider-background" to hover,
  )
  val uiFont = UIUtil.getLabelFont()
  val variables = colors.map { (name, color) -> "--vscode-$name: ${cssColor(color)};" } + listOf(
    "--vscode-font-family: '${uiFont.family}', sans-serif;",
    "--vscode-font-size: 13px;",
    "--vscode-font-weight: normal;",
    "--vscode-editor-font-family: '${scheme.editorFontName}', monospace;",
    "--vscode-editor-font-size: ${scheme.editorFontSize}px;",
  )
  return "<style>:root { ${variables.joinToString(" ")} color-scheme: ${if (JBColor.isBright()) "light" else "dark"}; } " +
         "body { background-color: var(--vscode-sideBar-background); color: var(--vscode-foreground); " +
         "font-family: var(--vscode-font-family); font-size: var(--vscode-font-size); }</style>"
}

/** VS Code puts these classes on the body element. */
internal fun webviewThemeClass(): String = if (JBColor.isBright()) "vscode-light" else "vscode-dark"

private fun cssColor(color: Color): String = "#" + ColorUtil.toHex(color, true)
