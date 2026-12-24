package dev.cobalt.go.highlighting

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
import dev.cobalt.go.lexer.GoLexer
import dev.cobalt.go.lexer.GoTokenTypes

object GoHighlighterColors {
  val KEYWORD: TextAttributesKey = createTextAttributesKey("GO_KEYWORD", DefaultLanguageHighlighterColors.KEYWORD)
  val BUILTIN: TextAttributesKey = createTextAttributesKey("GO_BUILTIN", DefaultLanguageHighlighterColors.PREDEFINED_SYMBOL)
  val IDENTIFIER: TextAttributesKey = createTextAttributesKey("GO_IDENTIFIER", DefaultLanguageHighlighterColors.IDENTIFIER)
  val NUMBER: TextAttributesKey = createTextAttributesKey("GO_NUMBER", DefaultLanguageHighlighterColors.NUMBER)
  val STRING: TextAttributesKey = createTextAttributesKey("GO_STRING", DefaultLanguageHighlighterColors.STRING)
  val LINE_COMMENT: TextAttributesKey = createTextAttributesKey("GO_LINE_COMMENT", DefaultLanguageHighlighterColors.LINE_COMMENT)
  val BLOCK_COMMENT: TextAttributesKey = createTextAttributesKey("GO_BLOCK_COMMENT", DefaultLanguageHighlighterColors.BLOCK_COMMENT)
  val OPERATOR: TextAttributesKey = createTextAttributesKey("GO_OPERATOR", DefaultLanguageHighlighterColors.OPERATION_SIGN)
  val BRACES: TextAttributesKey = createTextAttributesKey("GO_BRACES", DefaultLanguageHighlighterColors.BRACES)
  val BRACKETS: TextAttributesKey = createTextAttributesKey("GO_BRACKETS", DefaultLanguageHighlighterColors.BRACKETS)
  val PARENTHESES: TextAttributesKey = createTextAttributesKey("GO_PARENTHESES", DefaultLanguageHighlighterColors.PARENTHESES)
  val COMMA: TextAttributesKey = createTextAttributesKey("GO_COMMA", DefaultLanguageHighlighterColors.COMMA)
  val SEMICOLON: TextAttributesKey = createTextAttributesKey("GO_SEMICOLON", DefaultLanguageHighlighterColors.SEMICOLON)
  val DOT: TextAttributesKey = createTextAttributesKey("GO_DOT", DefaultLanguageHighlighterColors.DOT)
  val BAD_CHARACTER: TextAttributesKey = createTextAttributesKey("GO_BAD_CHARACTER", HighlighterColors.BAD_CHARACTER)
}

class GoSyntaxHighlighter : SyntaxHighlighterBase() {
  override fun getHighlightingLexer(): Lexer = GoLexer()

  override fun getTokenHighlights(tokenType: IElementType): Array<TextAttributesKey> = when (tokenType) {
    in GoTokenTypes.KEYWORDS -> pack(GoHighlighterColors.KEYWORD)
    GoTokenTypes.BUILTIN -> pack(GoHighlighterColors.BUILTIN)
    GoTokenTypes.IDENTIFIER -> pack(GoHighlighterColors.IDENTIFIER)
    GoTokenTypes.NUMBER -> pack(GoHighlighterColors.NUMBER)
    GoTokenTypes.STRING, GoTokenTypes.RAW_STRING, GoTokenTypes.RUNE -> pack(GoHighlighterColors.STRING)
    GoTokenTypes.LINE_COMMENT -> pack(GoHighlighterColors.LINE_COMMENT)
    GoTokenTypes.BLOCK_COMMENT -> pack(GoHighlighterColors.BLOCK_COMMENT)
    GoTokenTypes.LBRACE, GoTokenTypes.RBRACE -> pack(GoHighlighterColors.BRACES)
    GoTokenTypes.LBRACKET, GoTokenTypes.RBRACKET -> pack(GoHighlighterColors.BRACKETS)
    GoTokenTypes.LPAREN, GoTokenTypes.RPAREN -> pack(GoHighlighterColors.PARENTHESES)
    GoTokenTypes.COMMA -> pack(GoHighlighterColors.COMMA)
    GoTokenTypes.SEMICOLON -> pack(GoHighlighterColors.SEMICOLON)
    GoTokenTypes.DOT, GoTokenTypes.ELLIPSIS -> pack(GoHighlighterColors.DOT)
    GoTokenTypes.OPERATOR, GoTokenTypes.COLON -> pack(GoHighlighterColors.OPERATOR)
    TokenType.BAD_CHARACTER -> pack(GoHighlighterColors.BAD_CHARACTER)
    else -> TextAttributesKey.EMPTY_ARRAY
  }
}

class GoSyntaxHighlighterFactory : SyntaxHighlighterFactory() {
  override fun getSyntaxHighlighter(project: Project?, virtualFile: VirtualFile?): SyntaxHighlighter =
    GoSyntaxHighlighter()
}
