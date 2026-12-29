package dev.cobalt.cpp.highlighting

import com.intellij.icons.AllIcons
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.options.colors.AttributesDescriptor
import com.intellij.openapi.options.colors.ColorDescriptor
import com.intellij.openapi.options.colors.ColorSettingsPage
import dev.cobalt.cpp.CppBundle
import javax.swing.Icon

class CppColorSettingsPage : ColorSettingsPage {
  private val descriptors = arrayOf(
    AttributesDescriptor(CppBundle.message("cpp.color.keyword"), CppHighlighterColors.KEYWORD),
    AttributesDescriptor(CppBundle.message("cpp.color.type"), CppHighlighterColors.PRIMITIVE_TYPE),
    AttributesDescriptor(CppBundle.message("cpp.color.preprocessor"), CppHighlighterColors.PREPROCESSOR),
    AttributesDescriptor(CppBundle.message("cpp.color.identifier"), CppHighlighterColors.IDENTIFIER),
    AttributesDescriptor(CppBundle.message("cpp.color.number"), CppHighlighterColors.NUMBER),
    AttributesDescriptor(CppBundle.message("cpp.color.string"), CppHighlighterColors.STRING),
    AttributesDescriptor(CppBundle.message("cpp.color.comment.line"), CppHighlighterColors.LINE_COMMENT),
    AttributesDescriptor(CppBundle.message("cpp.color.comment.block"), CppHighlighterColors.BLOCK_COMMENT),
    AttributesDescriptor(CppBundle.message("cpp.color.operator"), CppHighlighterColors.OPERATOR),
    AttributesDescriptor(CppBundle.message("cpp.color.braces"), CppHighlighterColors.BRACES),
    AttributesDescriptor(CppBundle.message("cpp.color.brackets"), CppHighlighterColors.BRACKETS),
    AttributesDescriptor(CppBundle.message("cpp.color.parentheses"), CppHighlighterColors.PARENTHESES),
    AttributesDescriptor(CppBundle.message("cpp.color.punctuation"), CppHighlighterColors.PUNCTUATION),
  )

  override fun getIcon(): Icon = AllIcons.General.Language
  override fun getHighlighter(): SyntaxHighlighter = CppSyntaxHighlighter()
  override fun getDemoText(): String = """
    // Cobalt C++ sample
    #include <iostream>

    struct Server {
      int port = 8080;
    };

    /* Entry point */
    int main() {
      Server srv;
      std::cout << "Listening on :" << srv.port << "\n";
      return 0;
    }
  """.trimIndent()

  override fun getAdditionalHighlightingTagToDescriptorMap(): Map<String, TextAttributesKey>? = null
  override fun getAttributeDescriptors(): Array<AttributesDescriptor> = descriptors
  override fun getColorDescriptors(): Array<ColorDescriptor> = ColorDescriptor.EMPTY_ARRAY
  override fun getDisplayName(): String = CppBundle.message("cpp.color.settings.display.name")
}
