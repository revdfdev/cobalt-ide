package dev.cobalt.web.highlighting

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
import dev.cobalt.web.lexer.WebLexer
import dev.cobalt.web.lexer.WebTokenTypes

object WebHighlighterColors {
  val KEYWORD: TextAttributesKey = createTextAttributesKey("COBALT_WEB_KEYWORD", DefaultLanguageHighlighterColors.KEYWORD)
  val BUILTIN_TYPE: TextAttributesKey = createTextAttributesKey("COBALT_WEB_BUILTIN_TYPE", DefaultLanguageHighlighterColors.PREDEFINED_SYMBOL)
  val IDENTIFIER: TextAttributesKey = createTextAttributesKey("COBALT_WEB_IDENTIFIER", DefaultLanguageHighlighterColors.IDENTIFIER)
  val NUMBER: TextAttributesKey = createTextAttributesKey("COBALT_WEB_NUMBER", DefaultLanguageHighlighterColors.NUMBER)
  val STRING: TextAttributesKey = createTextAttributesKey("COBALT_WEB_STRING", DefaultLanguageHighlighterColors.STRING)
  val LINE_COMMENT: TextAttributesKey = createTextAttributesKey("COBALT_WEB_LINE_COMMENT", DefaultLanguageHighlighterColors.LINE_COMMENT)
  val DOC_COMMENT: TextAttributesKey = createTextAttributesKey("COBALT_WEB_DOC_COMMENT", DefaultLanguageHighlighterColors.DOC_COMMENT)
  val BLOCK_COMMENT: TextAttributesKey = createTextAttributesKey("COBALT_WEB_BLOCK_COMMENT", DefaultLanguageHighlighterColors.BLOCK_COMMENT)
  val OPERATOR: TextAttributesKey = createTextAttributesKey("COBALT_WEB_OPERATOR", DefaultLanguageHighlighterColors.OPERATION_SIGN)
  val BRACES: TextAttributesKey = createTextAttributesKey("COBALT_WEB_BRACES", DefaultLanguageHighlighterColors.BRACES)
  val BRACKETS: TextAttributesKey = createTextAttributesKey("COBALT_WEB_BRACKETS", DefaultLanguageHighlighterColors.BRACKETS)
  val PARENTHESES: TextAttributesKey = createTextAttributesKey("COBALT_WEB_PARENTHESES", DefaultLanguageHighlighterColors.PARENTHESES)
  val PUNCTUATION: TextAttributesKey = createTextAttributesKey("COBALT_WEB_PUNCTUATION", DefaultLanguageHighlighterColors.COMMA)
  val BAD_CHARACTER: TextAttributesKey = createTextAttributesKey("COBALT_WEB_BAD_CHARACTER", HighlighterColors.BAD_CHARACTER)
}

class WebSyntaxHighlighter : SyntaxHighlighterBase() {
  override fun getHighlightingLexer(): Lexer = WebLexer()

  override fun getTokenHighlights(tokenType: IElementType): Array<TextAttributesKey> = when (tokenType) {
    in WebTokenTypes.KEYWORDS -> pack(WebHighlighterColors.KEYWORD)
    WebTokenTypes.BUILTIN_TYPE -> pack(WebHighlighterColors.BUILTIN_TYPE)
    WebTokenTypes.IDENTIFIER -> pack(WebHighlighterColors.IDENTIFIER)
    WebTokenTypes.NUMBER -> pack(WebHighlighterColors.NUMBER)
    WebTokenTypes.STRING, WebTokenTypes.TEMPLATE_STRING, WebTokenTypes.REGEX -> pack(WebHighlighterColors.STRING)
    WebTokenTypes.LINE_COMMENT -> pack(WebHighlighterColors.LINE_COMMENT)
    WebTokenTypes.DOC_COMMENT -> pack(WebHighlighterColors.DOC_COMMENT)
    WebTokenTypes.BLOCK_COMMENT -> pack(WebHighlighterColors.BLOCK_COMMENT)
    WebTokenTypes.LBRACE, WebTokenTypes.RBRACE -> pack(WebHighlighterColors.BRACES)
    WebTokenTypes.LBRACKET, WebTokenTypes.RBRACKET -> pack(WebHighlighterColors.BRACKETS)
    WebTokenTypes.LPAREN, WebTokenTypes.RPAREN -> pack(WebHighlighterColors.PARENTHESES)
    WebTokenTypes.COMMA, WebTokenTypes.SEMICOLON, WebTokenTypes.DOT -> pack(WebHighlighterColors.PUNCTUATION)
    WebTokenTypes.OPERATOR, WebTokenTypes.COLON -> pack(WebHighlighterColors.OPERATOR)
    TokenType.BAD_CHARACTER -> pack(WebHighlighterColors.BAD_CHARACTER)
    else -> TextAttributesKey.EMPTY_ARRAY
  }
}

class WebSyntaxHighlighterFactory : SyntaxHighlighterFactory() {
  override fun getSyntaxHighlighter(project: Project?, virtualFile: VirtualFile?): SyntaxHighlighter =
    WebSyntaxHighlighter()
}
