package dev.cobalt.rust.highlighting

import com.intellij.icons.AllIcons
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.options.colors.AttributesDescriptor
import com.intellij.openapi.options.colors.ColorDescriptor
import com.intellij.openapi.options.colors.ColorSettingsPage
import dev.cobalt.rust.RustBundle
import javax.swing.Icon

class RustColorSettingsPage : ColorSettingsPage {
  private val descriptors = arrayOf(
    AttributesDescriptor(RustBundle.message("rust.color.keyword"), RustHighlighterColors.KEYWORD),
    AttributesDescriptor(RustBundle.message("rust.color.type"), RustHighlighterColors.PRIMITIVE_TYPE),
    AttributesDescriptor(RustBundle.message("rust.color.identifier"), RustHighlighterColors.IDENTIFIER),
    AttributesDescriptor(RustBundle.message("rust.color.lifetime"), RustHighlighterColors.LIFETIME),
    AttributesDescriptor(RustBundle.message("rust.color.number"), RustHighlighterColors.NUMBER),
    AttributesDescriptor(RustBundle.message("rust.color.string"), RustHighlighterColors.STRING),
    AttributesDescriptor(RustBundle.message("rust.color.comment.line"), RustHighlighterColors.LINE_COMMENT),
    AttributesDescriptor(RustBundle.message("rust.color.comment.block"), RustHighlighterColors.BLOCK_COMMENT),
    AttributesDescriptor(RustBundle.message("rust.color.operator"), RustHighlighterColors.OPERATOR),
    AttributesDescriptor(RustBundle.message("rust.color.braces"), RustHighlighterColors.BRACES),
    AttributesDescriptor(RustBundle.message("rust.color.brackets"), RustHighlighterColors.BRACKETS),
    AttributesDescriptor(RustBundle.message("rust.color.parentheses"), RustHighlighterColors.PARENTHESES),
    AttributesDescriptor(RustBundle.message("rust.color.comma"), RustHighlighterColors.COMMA),
    AttributesDescriptor(RustBundle.message("rust.color.semicolon"), RustHighlighterColors.SEMICOLON),
    AttributesDescriptor(RustBundle.message("rust.color.dot"), RustHighlighterColors.DOT),
  )

  override fun getIcon(): Icon = AllIcons.Language.Rust
  override fun getHighlighter(): SyntaxHighlighter = RustSyntaxHighlighter()
  override fun getDemoText(): String = """
    // Cobalt Rust sample
    pub struct Config<'a> {
        pub host: &'a str,
        pub port: u16,
    }

    /* Entry point */
    fn main() {
        let cfg = Config { host: "127.0.0.1", port: 8080 };
        println!("Listening on {}:{}", cfg.host, cfg.port);
    }
  """.trimIndent()

  override fun getAdditionalHighlightingTagToDescriptorMap(): Map<String, TextAttributesKey>? = null
  override fun getAttributeDescriptors(): Array<AttributesDescriptor> = descriptors
  override fun getColorDescriptors(): Array<ColorDescriptor> = ColorDescriptor.EMPTY_ARRAY
  override fun getDisplayName(): String = RustBundle.message("rust.color.settings.display.name")
}
