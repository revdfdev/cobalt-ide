package dev.cobalt.go.highlighting

import com.intellij.icons.AllIcons
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.options.colors.AttributesDescriptor
import com.intellij.openapi.options.colors.ColorDescriptor
import com.intellij.openapi.options.colors.ColorSettingsPage
import dev.cobalt.go.GoBundle
import javax.swing.Icon

class GoColorSettingsPage : ColorSettingsPage {
  private val descriptors = arrayOf(
    AttributesDescriptor(GoBundle.message("go.color.keyword"), GoHighlighterColors.KEYWORD),
    AttributesDescriptor(GoBundle.message("go.color.builtin"), GoHighlighterColors.BUILTIN),
    AttributesDescriptor(GoBundle.message("go.color.identifier"), GoHighlighterColors.IDENTIFIER),
    AttributesDescriptor(GoBundle.message("go.color.number"), GoHighlighterColors.NUMBER),
    AttributesDescriptor(GoBundle.message("go.color.string"), GoHighlighterColors.STRING),
    AttributesDescriptor(GoBundle.message("go.color.comment.line"), GoHighlighterColors.LINE_COMMENT),
    AttributesDescriptor(GoBundle.message("go.color.comment.block"), GoHighlighterColors.BLOCK_COMMENT),
    AttributesDescriptor(GoBundle.message("go.color.operator"), GoHighlighterColors.OPERATOR),
    AttributesDescriptor(GoBundle.message("go.color.braces"), GoHighlighterColors.BRACES),
    AttributesDescriptor(GoBundle.message("go.color.brackets"), GoHighlighterColors.BRACKETS),
    AttributesDescriptor(GoBundle.message("go.color.parentheses"), GoHighlighterColors.PARENTHESES),
    AttributesDescriptor(GoBundle.message("go.color.comma"), GoHighlighterColors.COMMA),
    AttributesDescriptor(GoBundle.message("go.color.semicolon"), GoHighlighterColors.SEMICOLON),
    AttributesDescriptor(GoBundle.message("go.color.dot"), GoHighlighterColors.DOT),
  )

  override fun getIcon(): Icon = AllIcons.Language.Go
  override fun getHighlighter(): SyntaxHighlighter = GoSyntaxHighlighter()
  override fun getDemoText(): String = """
    // Cobalt Go sample
    package main

    import (
    	"fmt"
    )

    /* Server holds port configuration */
    type Server struct {
    	Port int
    }

    func main() {
    	srv := Server{Port: 8080}
    	fmt.Printf("Listening on :%d\n", srv.Port)
    }
  """.trimIndent()

  override fun getAdditionalHighlightingTagToDescriptorMap(): Map<String, TextAttributesKey>? = null
  override fun getAttributeDescriptors(): Array<AttributesDescriptor> = descriptors
  override fun getColorDescriptors(): Array<ColorDescriptor> = ColorDescriptor.EMPTY_ARRAY
  override fun getDisplayName(): String = GoBundle.message("go.color.settings.display.name")
}
