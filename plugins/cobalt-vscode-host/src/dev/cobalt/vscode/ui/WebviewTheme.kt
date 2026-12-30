package dev.cobalt.vscode.ui

import com.intellij.openapi.editor.colors.EditorColorsManager
import com.intellij.ui.ColorUtil
import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.UIUtil
import java.awt.Color

internal fun webviewThemeStyle(): String = "<style id=\"_defaultStyles\">${webviewThemeCss()}</style>"

/** Returns the `--vscode-*` variables of the current IDE theme. The pages of the extensions take their colors from them. */
internal fun webviewThemeCss(): String {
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
    "textPreformat-background" to scheme.defaultBackground,
    "sideBar-background" to JBUI.CurrentTheme.ToolWindow.background(),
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
  return ":root { ${variables.joinToString(" ")} color-scheme: ${if (JBColor.isBright()) "light" else "dark"}; }\n$DEFAULT_RULES"
}

/** VS Code puts these classes on the body element. */
internal fun webviewThemeClass(): String = if (JBColor.isBright()) "vscode-light" else "vscode-dark"

/** The rules that VS Code gives to each page. The layer lets every rule of the page win. */
private const val DEFAULT_RULES = """
@layer vscode-default {
  html { scrollbar-color: var(--vscode-scrollbarSlider-background) var(--vscode-editor-background); }
  body {
    overscroll-behavior-x: none;
    background-color: var(--vscode-sideBar-background);
    color: var(--vscode-editor-foreground);
    font-family: var(--vscode-font-family);
    font-weight: var(--vscode-font-weight);
    font-size: var(--vscode-font-size);
    margin: 0;
    padding: 0 20px;
  }
  img, video { max-width: 100%; max-height: 100%; }
  a, a code { color: var(--vscode-textLink-foreground); }
  a:hover { color: var(--vscode-textLink-activeForeground); }
  a:focus, input:focus, select:focus, textarea:focus { outline: 1px solid var(--vscode-focusBorder); outline-offset: -1px; }
  code {
    font-family: var(--vscode-editor-font-family);
    color: var(--vscode-textPreformat-foreground);
    background-color: var(--vscode-textPreformat-background);
    padding: 1px 3px;
    border-radius: 4px;
  }
  pre code { background-color: transparent; padding: 0; }
  ::-webkit-scrollbar { width: 10px; height: 10px; }
  ::-webkit-scrollbar-thumb { background-color: var(--vscode-scrollbarSlider-background); }
}
"""

private fun cssColor(color: Color): String = "#" + ColorUtil.toHex(color, true)
