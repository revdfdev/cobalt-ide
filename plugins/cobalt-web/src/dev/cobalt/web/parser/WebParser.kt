package dev.cobalt.web.parser

import com.intellij.lang.ASTNode
import com.intellij.lang.PsiBuilder
import com.intellij.lang.PsiParser
import com.intellij.psi.tree.IElementType
import dev.cobalt.web.lexer.WebTokenTypes

class WebParser : PsiParser {
  override fun parse(root: IElementType, builder: PsiBuilder): ASTNode {
    val rootMarker = builder.mark()
    while (!builder.eof()) {
      when (builder.tokenType) {
        WebTokenTypes.KW_IMPORT -> parseStatement(builder, WebElementTypes.IMPORT_DECL)
        WebTokenTypes.KW_EXPORT -> parseStatement(builder, WebElementTypes.EXPORT_DECL)
        WebTokenTypes.KW_FUNCTION -> parseDeclWithBlock(builder, WebElementTypes.FUNCTION_DECL)
        WebTokenTypes.KW_CLASS -> parseDeclWithBlock(builder, WebElementTypes.CLASS_DECL)
        WebTokenTypes.KW_INTERFACE -> parseDeclWithBlock(builder, WebElementTypes.INTERFACE_DECL)
        WebTokenTypes.KW_ENUM -> parseDeclWithBlock(builder, WebElementTypes.ENUM_DECL)
        WebTokenTypes.KW_TYPE -> parseStatement(builder, WebElementTypes.TYPE_DECL)
        WebTokenTypes.KW_CONST, WebTokenTypes.KW_LET, WebTokenTypes.KW_VAR -> parseStatement(builder, WebElementTypes.VAR_DECL)
        WebTokenTypes.LBRACE -> parseBlock(builder)
        else -> builder.advanceLexer()
      }
    }
    rootMarker.done(root)
    return builder.treeBuilt
  }

  private fun parseDeclWithBlock(builder: PsiBuilder, elementType: IElementType) {
    val marker = builder.mark()
    builder.advanceLexer()
    while (!builder.eof() &&
      builder.tokenType != WebTokenTypes.LBRACE &&
      builder.tokenType != WebTokenTypes.SEMICOLON
    ) {
      builder.advanceLexer()
    }
    if (builder.tokenType == WebTokenTypes.LBRACE) {
      parseBlock(builder)
    } else if (builder.tokenType == WebTokenTypes.SEMICOLON) {
      builder.advanceLexer()
    }
    marker.done(elementType)
  }

  private fun parseStatement(builder: PsiBuilder, elementType: IElementType) {
    val marker = builder.mark()
    builder.advanceLexer()
    while (!builder.eof() && builder.tokenType != WebTokenTypes.SEMICOLON) {
      if (builder.tokenType == WebTokenTypes.LBRACE) {
        parseBlock(builder)
      } else {
        builder.advanceLexer()
      }
    }
    if (builder.tokenType == WebTokenTypes.SEMICOLON) {
      builder.advanceLexer()
    }
    marker.done(elementType)
  }

  private fun parseBlock(builder: PsiBuilder) {
    val marker = builder.mark()
    var depth = 0
    while (!builder.eof()) {
      when (builder.tokenType) {
        WebTokenTypes.LBRACE -> {
          depth++
          builder.advanceLexer()
        }
        WebTokenTypes.RBRACE -> {
          depth--
          builder.advanceLexer()
          if (depth <= 0) break
        }
        else -> builder.advanceLexer()
      }
    }
    marker.done(WebElementTypes.BLOCK)
  }
}
