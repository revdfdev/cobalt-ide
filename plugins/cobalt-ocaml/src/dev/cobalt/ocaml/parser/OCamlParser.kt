package dev.cobalt.ocaml.parser

import com.intellij.lang.ASTNode
import com.intellij.lang.PsiBuilder
import com.intellij.lang.PsiParser
import com.intellij.psi.tree.IElementType
import dev.cobalt.ocaml.lexer.OCamlTokenTypes

class OCamlParser : PsiParser {
  override fun parse(root: IElementType, builder: PsiBuilder): ASTNode {
    val rootMarker = builder.mark()
    while (!builder.eof()) {
      when (builder.tokenType) {
        OCamlTokenTypes.KW_LET -> parseTopLevel(builder, OCamlElementTypes.LET_BINDING)
        OCamlTokenTypes.KW_TYPE -> parseTopLevel(builder, OCamlElementTypes.TYPE_DECL)
        OCamlTokenTypes.KW_MODULE -> parseTopLevel(builder, OCamlElementTypes.MODULE_DECL)
        OCamlTokenTypes.KW_OPEN -> parseTopLevel(builder, OCamlElementTypes.OPEN_DECL)
        OCamlTokenTypes.KW_STRUCT, OCamlTokenTypes.KW_SIG -> parseBlock(builder)
        else -> builder.advanceLexer()
      }
    }
    rootMarker.done(root)
    return builder.treeBuilt
  }

  private fun parseTopLevel(builder: PsiBuilder, elementType: IElementType) {
    val marker = builder.mark()
    builder.advanceLexer()
    while (!builder.eof() &&
      builder.tokenType != OCamlTokenTypes.KW_LET &&
      builder.tokenType != OCamlTokenTypes.KW_TYPE &&
      builder.tokenType != OCamlTokenTypes.KW_MODULE &&
      builder.tokenType != OCamlTokenTypes.KW_OPEN
    ) {
      if (builder.tokenType == OCamlTokenTypes.KW_STRUCT || builder.tokenType == OCamlTokenTypes.KW_SIG) {
        parseBlock(builder)
      } else {
        builder.advanceLexer()
      }
    }
    marker.done(elementType)
  }

  private fun parseBlock(builder: PsiBuilder) {
    val marker = builder.mark()
    var depth = 0
    while (!builder.eof()) {
      when (builder.tokenType) {
        OCamlTokenTypes.KW_STRUCT, OCamlTokenTypes.KW_SIG, OCamlTokenTypes.KW_BEGIN -> {
          depth++
          builder.advanceLexer()
        }
        OCamlTokenTypes.KW_END -> {
          depth--
          builder.advanceLexer()
          if (depth <= 0) break
        }
        else -> builder.advanceLexer()
      }
    }
    marker.done(OCamlElementTypes.STRUCT_BLOCK)
  }
}
