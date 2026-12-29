package dev.cobalt.erlang.parser

import com.intellij.lang.ASTNode
import com.intellij.lang.PsiBuilder
import com.intellij.lang.PsiParser
import com.intellij.psi.tree.IElementType
import dev.cobalt.erlang.lexer.ErlangTokenTypes

class ErlangParser : PsiParser {
  override fun parse(root: IElementType, builder: PsiBuilder): ASTNode {
    val rootMarker = builder.mark()
    while (!builder.eof()) {
      when (builder.tokenType) {
        ErlangTokenTypes.MINUS -> parseForm(builder, ErlangElementTypes.ATTRIBUTE)
        ErlangTokenTypes.ATOM, ErlangTokenTypes.QUOTED_ATOM -> parseForm(builder, ErlangElementTypes.FORM)
        ErlangTokenTypes.LBRACE -> parseTuple(builder)
        else -> builder.advanceLexer()
      }
    }
    rootMarker.done(root)
    return builder.treeBuilt
  }

  private fun parseForm(builder: PsiBuilder, elementType: IElementType) {
    val marker = builder.mark()
    while (!builder.eof()) {
      when (builder.tokenType) {
        ErlangTokenTypes.LBRACE -> parseTuple(builder)
        ErlangTokenTypes.DOT -> {
          builder.advanceLexer()
          break
        }
        else -> builder.advanceLexer()
      }
    }
    marker.done(elementType)
  }

  private fun parseTuple(builder: PsiBuilder) {
    val marker = builder.mark()
    var depth = 0
    while (!builder.eof()) {
      when (builder.tokenType) {
        ErlangTokenTypes.LBRACE -> {
          depth++
          builder.advanceLexer()
        }
        ErlangTokenTypes.RBRACE -> {
          depth--
          builder.advanceLexer()
          if (depth <= 0) break
        }
        else -> builder.advanceLexer()
      }
    }
    marker.done(ErlangElementTypes.TUPLE)
  }
}
