package dev.cobalt.ocaml.highlighting

import com.intellij.icons.AllIcons
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.options.colors.AttributesDescriptor
import com.intellij.openapi.options.colors.ColorDescriptor
import com.intellij.openapi.options.colors.ColorSettingsPage
import dev.cobalt.ocaml.OCamlBundle
import javax.swing.Icon

class OCamlColorSettingsPage : ColorSettingsPage {
  private val descriptors = arrayOf(
    AttributesDescriptor(OCamlBundle.message("ocaml.color.keyword"), OCamlHighlighterColors.KEYWORD),
    AttributesDescriptor(OCamlBundle.message("ocaml.color.constructor"), OCamlHighlighterColors.CONSTRUCTOR),
    AttributesDescriptor(OCamlBundle.message("ocaml.color.identifier"), OCamlHighlighterColors.IDENTIFIER),
    AttributesDescriptor(OCamlBundle.message("ocaml.color.number"), OCamlHighlighterColors.NUMBER),
    AttributesDescriptor(OCamlBundle.message("ocaml.color.string"), OCamlHighlighterColors.STRING),
    AttributesDescriptor(OCamlBundle.message("ocaml.color.comment"), OCamlHighlighterColors.COMMENT),
    AttributesDescriptor(OCamlBundle.message("ocaml.color.operator"), OCamlHighlighterColors.OPERATOR),
    AttributesDescriptor(OCamlBundle.message("ocaml.color.braces"), OCamlHighlighterColors.BRACES),
    AttributesDescriptor(OCamlBundle.message("ocaml.color.brackets"), OCamlHighlighterColors.BRACKETS),
    AttributesDescriptor(OCamlBundle.message("ocaml.color.parentheses"), OCamlHighlighterColors.PARENTHESES),
    AttributesDescriptor(OCamlBundle.message("ocaml.color.punctuation"), OCamlHighlighterColors.PUNCTUATION),
  )

  override fun getIcon(): Icon = AllIcons.General.Language
  override fun getHighlighter(): SyntaxHighlighter = OCamlSyntaxHighlighter()
  override fun getDemoText(): String = """
    (* Cobalt OCaml sample *)
    type status =
      | Ready of int
      | Stopped

    let describe = function
      | Ready port -> Printf.sprintf "Listening on %d" port
      | Stopped -> "Stopped"
  """.trimIndent()

  override fun getAdditionalHighlightingTagToDescriptorMap(): Map<String, TextAttributesKey>? = null
  override fun getAttributeDescriptors(): Array<AttributesDescriptor> = descriptors
  override fun getColorDescriptors(): Array<ColorDescriptor> = ColorDescriptor.EMPTY_ARRAY
  override fun getDisplayName(): String = OCamlBundle.message("ocaml.color.settings.display.name")
}
