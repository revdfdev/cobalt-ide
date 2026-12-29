package dev.cobalt.web.highlighting

import com.intellij.icons.AllIcons
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.options.colors.AttributesDescriptor
import com.intellij.openapi.options.colors.ColorDescriptor
import com.intellij.openapi.options.colors.ColorSettingsPage
import dev.cobalt.web.WebBundle
import javax.swing.Icon

class WebColorSettingsPage : ColorSettingsPage {
  private val descriptors = arrayOf(
    AttributesDescriptor(WebBundle.message("web.color.keyword"), WebHighlighterColors.KEYWORD),
    AttributesDescriptor(WebBundle.message("web.color.type"), WebHighlighterColors.BUILTIN_TYPE),
    AttributesDescriptor(WebBundle.message("web.color.identifier"), WebHighlighterColors.IDENTIFIER),
    AttributesDescriptor(WebBundle.message("web.color.number"), WebHighlighterColors.NUMBER),
    AttributesDescriptor(WebBundle.message("web.color.string"), WebHighlighterColors.STRING),
    AttributesDescriptor(WebBundle.message("web.color.comment.line"), WebHighlighterColors.LINE_COMMENT),
    AttributesDescriptor(WebBundle.message("web.color.comment.block"), WebHighlighterColors.BLOCK_COMMENT),
    AttributesDescriptor(WebBundle.message("web.color.operator"), WebHighlighterColors.OPERATOR),
    AttributesDescriptor(WebBundle.message("web.color.braces"), WebHighlighterColors.BRACES),
    AttributesDescriptor(WebBundle.message("web.color.brackets"), WebHighlighterColors.BRACKETS),
    AttributesDescriptor(WebBundle.message("web.color.parentheses"), WebHighlighterColors.PARENTHESES),
    AttributesDescriptor(WebBundle.message("web.color.punctuation"), WebHighlighterColors.PUNCTUATION),
  )

  override fun getIcon(): Icon = AllIcons.General.Language
  override fun getHighlighter(): SyntaxHighlighter = WebSyntaxHighlighter()
  override fun getDemoText(): String = """
    // Cobalt React / TypeScript sample
    import { useState } from "react";

    export interface CounterProps {
      initial?: number;
    }

    /* Simple counter component */
    export function Counter({ initial = 0 }: CounterProps) {
      const [count, setCount] = useState<number>(initial);
      return <button onClick={() => setCount(count + 1)}>{`Count: ${'$'}{count}`}</button>;
    }
  """.trimIndent()

  override fun getAdditionalHighlightingTagToDescriptorMap(): Map<String, TextAttributesKey>? = null
  override fun getAttributeDescriptors(): Array<AttributesDescriptor> = descriptors
  override fun getColorDescriptors(): Array<ColorDescriptor> = ColorDescriptor.EMPTY_ARRAY
  override fun getDisplayName(): String = WebBundle.message("web.color.settings.display.name")
}
