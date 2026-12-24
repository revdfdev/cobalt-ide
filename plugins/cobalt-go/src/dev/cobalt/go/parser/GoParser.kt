package dev.cobalt.go.parser

import com.intellij.lang.ASTNode
import com.intellij.lang.PsiBuilder
import com.intellij.lang.PsiParser
import com.intellij.psi.tree.IElementType
import dev.cobalt.go.lexer.GoTokenTypes

class GoParser : PsiParser {
  override fun parse(root: IElementType, builder: PsiBuilder): ASTNode {
    val rootMarker = builder.mark()
    while (!builder.eof()) {
      when (builder.tokenType) {
        GoTokenTypes.KW_PACKAGE -> parsePackageClause(builder)
        GoTokenTypes.KW_IMPORT -> parseImportDecl(builder)
        GoTokenTypes.KW_FUNC -> parseFuncDecl(builder)
        GoTokenTypes.KW_TYPE -> parseTypeDecl(builder)
        GoTokenTypes.KW_VAR -> parseSimpleDecl(builder, GoElementTypes.VAR_DECL)
        GoTokenTypes.KW_CONST -> parseSimpleDecl(builder, GoElementTypes.CONST_DECL)
        GoTokenTypes.LBRACE -> parseBlock(builder)
        else -> builder.advanceLexer()
      }
    }
    rootMarker.done(root)
    return builder.treeBuilt
  }

  private fun parsePackageClause(builder: PsiBuilder) {
    val marker = builder.mark()
    builder.advanceLexer() // package
    if (builder.tokenType == GoTokenTypes.IDENTIFIER) {
      builder.advanceLexer()
    }
    marker.done(GoElementTypes.PACKAGE_CLAUSE)
  }

  private fun parseImportDecl(builder: PsiBuilder) {
    val marker = builder.mark()
    builder.advanceLexer() // import
    if (builder.tokenType == GoTokenTypes.LPAREN) {
      parseBalanced(builder, GoTokenTypes.LPAREN, GoTokenTypes.RPAREN)
    } else {
      while (!builder.eof() &&
        builder.tokenType != GoTokenTypes.SEMICOLON &&
        builder.tokenType != GoTokenTypes.KW_IMPORT &&
        builder.tokenType != GoTokenTypes.KW_FUNC &&
        builder.tokenType != GoTokenTypes.KW_TYPE &&
        builder.tokenType != GoTokenTypes.KW_VAR &&
        builder.tokenType != GoTokenTypes.KW_CONST
      ) {
        val t = builder.tokenType
        builder.advanceLexer()
        if (t == GoTokenTypes.STRING || t == GoTokenTypes.RAW_STRING) break
      }
    }
    marker.done(GoElementTypes.IMPORT_DECL)
  }

  private fun parseFuncDecl(builder: PsiBuilder) {
    val marker = builder.mark()
    builder.advanceLexer() // func
    while (!builder.eof() &&
      builder.tokenType != GoTokenTypes.LBRACE &&
      builder.tokenType != GoTokenTypes.SEMICOLON &&
      builder.tokenType != GoTokenTypes.KW_FUNC &&
      builder.tokenType != GoTokenTypes.KW_TYPE &&
      builder.tokenType != GoTokenTypes.KW_VAR &&
      builder.tokenType != GoTokenTypes.KW_CONST
    ) {
      builder.advanceLexer()
    }
    if (builder.tokenType == GoTokenTypes.LBRACE) {
      parseBlock(builder)
    }
    marker.done(GoElementTypes.FUNC_DECL)
  }

  private fun parseTypeDecl(builder: PsiBuilder) {
    val marker = builder.mark()
    builder.advanceLexer() // type
    if (builder.tokenType == GoTokenTypes.LPAREN) {
      parseBalanced(builder, GoTokenTypes.LPAREN, GoTokenTypes.RPAREN)
    } else {
      while (!builder.eof() &&
        builder.tokenType != GoTokenTypes.SEMICOLON &&
        builder.tokenType != GoTokenTypes.KW_FUNC &&
        builder.tokenType != GoTokenTypes.KW_TYPE &&
        builder.tokenType != GoTokenTypes.KW_VAR &&
        builder.tokenType != GoTokenTypes.KW_CONST
      ) {
        if (builder.tokenType == GoTokenTypes.LBRACE) {
          parseBlock(builder)
          break
        }
        builder.advanceLexer()
      }
    }
    marker.done(GoElementTypes.TYPE_DECL)
  }

  private fun parseSimpleDecl(builder: PsiBuilder, elementType: IElementType) {
    val marker = builder.mark()
    builder.advanceLexer() // var / const
    if (builder.tokenType == GoTokenTypes.LPAREN) {
      parseBalanced(builder, GoTokenTypes.LPAREN, GoTokenTypes.RPAREN)
    } else {
      while (!builder.eof() &&
        builder.tokenType != GoTokenTypes.SEMICOLON &&
        builder.tokenType != GoTokenTypes.KW_FUNC &&
        builder.tokenType != GoTokenTypes.KW_TYPE &&
        builder.tokenType != GoTokenTypes.KW_VAR &&
        builder.tokenType != GoTokenTypes.KW_CONST
      ) {
        if (builder.tokenType == GoTokenTypes.LBRACE) {
          parseBlock(builder)
        } else {
          builder.advanceLexer()
        }
      }
    }
    marker.done(elementType)
  }

  private fun parseBlock(builder: PsiBuilder) {
    val marker = builder.mark()
    parseBalanced(builder, GoTokenTypes.LBRACE, GoTokenTypes.RBRACE)
    marker.done(GoElementTypes.BLOCK)
  }

  private fun parseBalanced(builder: PsiBuilder, open: IElementType, close: IElementType) {
    var depth = 0
    while (!builder.eof()) {
      val t = builder.tokenType
      if (t == open) depth++
      else if (t == close) {
        depth--
        builder.advanceLexer()
        if (depth <= 0) return
        continue
      }
      builder.advanceLexer()
    }
  }
}
