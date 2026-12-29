package dev.cobalt.erlang.highlighting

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
import dev.cobalt.erlang.lexer.ErlangLexer
import dev.cobalt.erlang.lexer.ErlangTokenTypes

object ErlangHighlighterColors {
  val KEYWORD: TextAttributesKey = createTextAttributesKey("ERLANG_KEYWORD", DefaultLanguageHighlighterColors.KEYWORD)
  val ATOM: TextAttributesKey = createTextAttributesKey("ERLANG_ATOM", DefaultLanguageHighlighterColors.CONSTANT)
  val VARIABLE: TextAttributesKey = createTextAttributesKey("ERLANG_VARIABLE", DefaultLanguageHighlighterColors.IDENTIFIER)
  val MACRO: TextAttributesKey = createTextAttributesKey("ERLANG_MACRO", DefaultLanguageHighlighterColors.METADATA)
  val NUMBER: TextAttributesKey = createTextAttributesKey("ERLANG_NUMBER", DefaultLanguageHighlighterColors.NUMBER)
  val STRING: TextAttributesKey = createTextAttributesKey("ERLANG_STRING", DefaultLanguageHighlighterColors.STRING)
  val COMMENT: TextAttributesKey = createTextAttributesKey("ERLANG_COMMENT", DefaultLanguageHighlighterColors.LINE_COMMENT)
  val OPERATOR: TextAttributesKey = createTextAttributesKey("ERLANG_OPERATOR", DefaultLanguageHighlighterColors.OPERATION_SIGN)
  val BRACES: TextAttributesKey = createTextAttributesKey("ERLANG_BRACES", DefaultLanguageHighlighterColors.BRACES)
  val BRACKETS: TextAttributesKey = createTextAttributesKey("ERLANG_BRACKETS", DefaultLanguageHighlighterColors.BRACKETS)
  val PARENTHESES: TextAttributesKey = createTextAttributesKey("ERLANG_PARENTHESES", DefaultLanguageHighlighterColors.PARENTHESES)
  val PUNCTUATION: TextAttributesKey = createTextAttributesKey("ERLANG_PUNCTUATION", DefaultLanguageHighlighterColors.COMMA)
  val BAD_CHARACTER: TextAttributesKey = createTextAttributesKey("ERLANG_BAD_CHARACTER", HighlighterColors.BAD_CHARACTER)
}

class ErlangSyntaxHighlighter : SyntaxHighlighterBase() {
  override fun getHighlightingLexer(): Lexer = ErlangLexer()

  override fun getTokenHighlights(tokenType: IElementType): Array<TextAttributesKey> = when (tokenType) {
    in ErlangTokenTypes.KEYWORDS -> pack(ErlangHighlighterColors.KEYWORD)
    ErlangTokenTypes.ATOM, ErlangTokenTypes.QUOTED_ATOM -> pack(ErlangHighlighterColors.ATOM)
    ErlangTokenTypes.VARIABLE -> pack(ErlangHighlighterColors.VARIABLE)
    ErlangTokenTypes.MACRO -> pack(ErlangHighlighterColors.MACRO)
    ErlangTokenTypes.NUMBER -> pack(ErlangHighlighterColors.NUMBER)
    ErlangTokenTypes.STRING, ErlangTokenTypes.CHAR -> pack(ErlangHighlighterColors.STRING)
    ErlangTokenTypes.COMMENT -> pack(ErlangHighlighterColors.COMMENT)
    ErlangTokenTypes.LBRACE, ErlangTokenTypes.RBRACE -> pack(ErlangHighlighterColors.BRACES)
    ErlangTokenTypes.LBRACKET, ErlangTokenTypes.RBRACKET -> pack(ErlangHighlighterColors.BRACKETS)
    ErlangTokenTypes.LPAREN, ErlangTokenTypes.RPAREN -> pack(ErlangHighlighterColors.PARENTHESES)
    ErlangTokenTypes.COMMA, ErlangTokenTypes.SEMICOLON, ErlangTokenTypes.DOT -> pack(ErlangHighlighterColors.PUNCTUATION)
    ErlangTokenTypes.OPERATOR, ErlangTokenTypes.ARROW, ErlangTokenTypes.MINUS, ErlangTokenTypes.COLON -> pack(ErlangHighlighterColors.OPERATOR)
    TokenType.BAD_CHARACTER -> pack(ErlangHighlighterColors.BAD_CHARACTER)
    else -> TextAttributesKey.EMPTY_ARRAY
  }
}

class ErlangSyntaxHighlighterFactory : SyntaxHighlighterFactory() {
  override fun getSyntaxHighlighter(project: Project?, virtualFile: VirtualFile?): SyntaxHighlighter =
    ErlangSyntaxHighlighter()
}
