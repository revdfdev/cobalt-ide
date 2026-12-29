package dev.cobalt.cpp.parser

import com.intellij.lang.ASTNode
import com.intellij.lang.PsiBuilder
import com.intellij.lang.PsiParser
import com.intellij.psi.tree.IElementType
import dev.cobalt.cpp.lexer.CppTokenTypes

class CppParser : PsiParser {
  override fun parse(root: IElementType, builder: PsiBuilder): ASTNode {
    val rootMarker = builder.mark()
    while (!builder.eof()) {
      when (builder.tokenType) {
        CppTokenTypes.KW_NAMESPACE -> parseDecl(builder, CppElementTypes.NAMESPACE_DECL)
        CppTokenTypes.KW_CLASS -> parseDecl(builder, CppElementTypes.CLASS_DECL)
        CppTokenTypes.KW_STRUCT -> parseDecl(builder, CppElementTypes.STRUCT_DECL)
        CppTokenTypes.KW_ENUM -> parseDecl(builder, CppElementTypes.ENUM_DECL)
        CppTokenTypes.KW_TEMPLATE -> parseDecl(builder, CppElementTypes.TEMPLATE_DECL)
        CppTokenTypes.LBRACE -> parseBlock(builder)
        else -> builder.advanceLexer()
      }
    }
    rootMarker.done(root)
    return builder.treeBuilt
  }

  private fun parseDecl(builder: PsiBuilder, elementType: IElementType) {
    val marker = builder.mark()
    builder.advanceLexer()
    while (!builder.eof() &&
      builder.tokenType != CppTokenTypes.LBRACE &&
      builder.tokenType != CppTokenTypes.SEMICOLON
    ) {
      builder.advanceLexer()
    }
    if (builder.tokenType == CppTokenTypes.LBRACE) {
      parseBlock(builder)
    }
    if (builder.tokenType == CppTokenTypes.SEMICOLON) {
      builder.advanceLexer()
    }
    marker.done(elementType)
  }

  private fun parseBlock(builder: PsiBuilder) {
    val marker = builder.mark()
    var depth = 0
    while (!builder.eof()) {
      when (builder.tokenType) {
        CppTokenTypes.LBRACE -> {
          depth++
          builder.advanceLexer()
        }
        CppTokenTypes.RBRACE -> {
          depth--
          builder.advanceLexer()
          if (depth <= 0) break
        }
        else -> builder.advanceLexer()
      }
    }
    marker.done(CppElementTypes.BLOCK)
  }
}
