package dev.cobalt.cpp.highlighting

import com.intellij.lexer.Lexer
import com.intellij.openapi.editor.DefaultLanguageHighlighterColors
import com.intellij.openapi.editor.HighlighterColors
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.editor.colors.TextAttributesKey.createTextAttributesKey
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.fileTypes.SyntaxHighlighterBase
import com.intellij.openapi.fileTypes.SyntaxHighlighterFactory
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import dev.cobalt.cpp.lexer.CppLexer
import dev.cobalt.cpp.lexer.CppTokenTypes

object CppHighlighterColors {
  val KEYWORD: TextAttributesKey = createTextAttributesKey("COBALT_CPP_KEYWORD", DefaultLanguageHighlighterColors.KEYWORD)
  val PRIMITIVE_TYPE: TextAttributesKey = createTextAttributesKey("COBALT_CPP_PRIMITIVE_TYPE", DefaultLanguageHighlighterColors.PREDEFINED_SYMBOL)
  val PREPROCESSOR: TextAttributesKey = createTextAttributesKey("COBALT_CPP_PREPROCESSOR", DefaultLanguageHighlighterColors.METADATA)
  val IDENTIFIER: TextAttributesKey = createTextAttributesKey("COBALT_CPP_IDENTIFIER", DefaultLanguageHighlighterColors.IDENTIFIER)
  val NUMBER: TextAttributesKey = createTextAttributesKey("COBALT_CPP_NUMBER", DefaultLanguageHighlighterColors.NUMBER)
  val STRING: TextAttributesKey = createTextAttributesKey("COBALT_CPP_STRING", DefaultLanguageHighlighterColors.STRING)
  val LINE_COMMENT: TextAttributesKey = createTextAttributesKey("COBALT_CPP_LINE_COMMENT", DefaultLanguageHighlighterColors.LINE_COMMENT)
  val BLOCK_COMMENT: TextAttributesKey = createTextAttributesKey("COBALT_CPP_BLOCK_COMMENT", DefaultLanguageHighlighterColors.BLOCK_COMMENT)
  val OPERATOR: TextAttributesKey = createTextAttributesKey("COBALT_CPP_OPERATOR", DefaultLanguageHighlighterColors.OPERATION_SIGN)
  val BRACES: TextAttributesKey = createTextAttributesKey("COBALT_CPP_BRACES", DefaultLanguageHighlighterColors.BRACES)
  val BRACKETS: TextAttributesKey = createTextAttributesKey("COBALT_CPP_BRACKETS", DefaultLanguageHighlighterColors.BRACKETS)
  val PARENTHESES: TextAttributesKey = createTextAttributesKey("COBALT_CPP_PARENTHESES", DefaultLanguageHighlighterColors.PARENTHESES)
  val PUNCTUATION: TextAttributesKey = createTextAttributesKey("COBALT_CPP_PUNCTUATION", DefaultLanguageHighlighterColors.COMMA)
  val BAD_CHARACTER: TextAttributesKey = createTextAttributesKey("COBALT_CPP_BAD_CHARACTER", HighlighterColors.BAD_CHARACTER)
}

class CppSyntaxHighlighter : SyntaxHighlighterBase() {
  override fun getHighlightingLexer(): Lexer = CppLexer()

  override fun getTokenHighlights(tokenType: IElementType): Array<TextAttributesKey> = when (tokenType) {
    in CppTokenTypes.KEYWORDS -> pack(CppHighlighterColors.KEYWORD)
    CppTokenTypes.PRIMITIVE_TYPE -> pack(CppHighlighterColors.PRIMITIVE_TYPE)
    CppTokenTypes.PREPROCESSOR -> pack(CppHighlighterColors.PREPROCESSOR)
    CppTokenTypes.IDENTIFIER -> pack(CppHighlighterColors.IDENTIFIER)
    CppTokenTypes.NUMBER -> pack(CppHighlighterColors.NUMBER)
    CppTokenTypes.STRING, CppTokenTypes.RAW_STRING, CppTokenTypes.CHAR -> pack(CppHighlighterColors.STRING)
    CppTokenTypes.LINE_COMMENT -> pack(CppHighlighterColors.LINE_COMMENT)
    CppTokenTypes.BLOCK_COMMENT -> pack(CppHighlighterColors.BLOCK_COMMENT)
    CppTokenTypes.LBRACE, CppTokenTypes.RBRACE -> pack(CppHighlighterColors.BRACES)
    CppTokenTypes.LBRACKET, CppTokenTypes.RBRACKET -> pack(CppHighlighterColors.BRACKETS)
    CppTokenTypes.LPAREN, CppTokenTypes.RPAREN -> pack(CppHighlighterColors.PARENTHESES)
    CppTokenTypes.COMMA, CppTokenTypes.SEMICOLON, CppTokenTypes.DOT -> pack(CppHighlighterColors.PUNCTUATION)
    CppTokenTypes.OPERATOR, CppTokenTypes.COLON -> pack(CppHighlighterColors.OPERATOR)
    TokenType.BAD_CHARACTER -> pack(CppHighlighterColors.BAD_CHARACTER)
    else -> TextAttributesKey.EMPTY_ARRAY
  }
}

class CppSyntaxHighlighterFactory : SyntaxHighlighterFactory() {
  override fun getSyntaxHighlighter(project: Project?, virtualFile: VirtualFile?): SyntaxHighlighter =
    CppSyntaxHighlighter()
}
