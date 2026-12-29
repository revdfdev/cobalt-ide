package dev.cobalt.rust.parser

import com.intellij.lang.ASTNode
import com.intellij.lang.PsiBuilder
import com.intellij.lang.PsiParser
import com.intellij.psi.tree.IElementType
import dev.cobalt.rust.lexer.RustTokenTypes

class RustParser : PsiParser {
  override fun parse(root: IElementType, builder: PsiBuilder): ASTNode {
    val rootMarker = builder.mark()
    while (!builder.eof()) {
      when (builder.tokenType) {
        RustTokenTypes.KW_FN -> parseItem(builder, RustElementTypes.FN_ITEM)
        RustTokenTypes.KW_STRUCT -> parseItem(builder, RustElementTypes.STRUCT_ITEM)
        RustTokenTypes.KW_ENUM -> parseItem(builder, RustElementTypes.ENUM_ITEM)
        RustTokenTypes.KW_TRAIT -> parseItem(builder, RustElementTypes.TRAIT_ITEM)
        RustTokenTypes.KW_IMPL -> parseItem(builder, RustElementTypes.IMPL_ITEM)
        RustTokenTypes.KW_MOD -> parseItem(builder, RustElementTypes.MOD_ITEM)
        RustTokenTypes.KW_USE -> parseSemicolonItem(builder, RustElementTypes.USE_ITEM)
        RustTokenTypes.KW_TYPE -> parseSemicolonItem(builder, RustElementTypes.TYPE_ITEM)
        RustTokenTypes.KW_CONST -> parseSemicolonItem(builder, RustElementTypes.CONST_ITEM)
        RustTokenTypes.KW_STATIC -> parseSemicolonItem(builder, RustElementTypes.STATIC_ITEM)
        RustTokenTypes.LBRACE -> parseBlock(builder)
        else -> builder.advanceLexer()
      }
    }
    rootMarker.done(root)
    return builder.treeBuilt
  }

  private fun parseItem(builder: PsiBuilder, elementType: IElementType) {
    val marker = builder.mark()
    builder.advanceLexer()
    while (!builder.eof() &&
      builder.tokenType != RustTokenTypes.SEMICOLON &&
      builder.tokenType != RustTokenTypes.LBRACE
    ) {
      builder.advanceLexer()
    }
    if (builder.tokenType == RustTokenTypes.LBRACE) {
      parseBlock(builder)
    } else if (builder.tokenType == RustTokenTypes.SEMICOLON) {
      builder.advanceLexer()
    }
    marker.done(elementType)
  }

  private fun parseSemicolonItem(builder: PsiBuilder, elementType: IElementType) {
    val marker = builder.mark()
    builder.advanceLexer()
    while (!builder.eof() && builder.tokenType != RustTokenTypes.SEMICOLON) {
      if (builder.tokenType == RustTokenTypes.LBRACE) {
        parseBlock(builder)
      } else {
        builder.advanceLexer()
      }
    }
    if (builder.tokenType == RustTokenTypes.SEMICOLON) {
      builder.advanceLexer()
    }
    marker.done(elementType)
  }

  private fun parseBlock(builder: PsiBuilder) {
    val marker = builder.mark()
    var depth = 0
    while (!builder.eof()) {
      when (builder.tokenType) {
        RustTokenTypes.LBRACE -> {
          depth++
          builder.advanceLexer()
        }
        RustTokenTypes.RBRACE -> {
          depth--
          builder.advanceLexer()
          if (depth <= 0) break
        }
        else -> builder.advanceLexer()
      }
    }
    marker.done(RustElementTypes.BLOCK)
  }
}
