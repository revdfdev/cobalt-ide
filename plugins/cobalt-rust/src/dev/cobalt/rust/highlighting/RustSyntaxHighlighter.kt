package dev.cobalt.rust.highlighting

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
import dev.cobalt.rust.lexer.RustLexer
import dev.cobalt.rust.lexer.RustTokenTypes

object RustHighlighterColors {
  val KEYWORD: TextAttributesKey = createTextAttributesKey("RUST_KEYWORD", DefaultLanguageHighlighterColors.KEYWORD)
  val PRIMITIVE_TYPE: TextAttributesKey = createTextAttributesKey("RUST_PRIMITIVE_TYPE", DefaultLanguageHighlighterColors.PREDEFINED_SYMBOL)
  val IDENTIFIER: TextAttributesKey = createTextAttributesKey("RUST_IDENTIFIER", DefaultLanguageHighlighterColors.IDENTIFIER)
  val LIFETIME: TextAttributesKey = createTextAttributesKey("RUST_LIFETIME", DefaultLanguageHighlighterColors.METADATA)
  val NUMBER: TextAttributesKey = createTextAttributesKey("RUST_NUMBER", DefaultLanguageHighlighterColors.NUMBER)
  val STRING: TextAttributesKey = createTextAttributesKey("RUST_STRING", DefaultLanguageHighlighterColors.STRING)
  val LINE_COMMENT: TextAttributesKey = createTextAttributesKey("RUST_LINE_COMMENT", DefaultLanguageHighlighterColors.LINE_COMMENT)
  val DOC_COMMENT: TextAttributesKey = createTextAttributesKey("RUST_DOC_COMMENT", DefaultLanguageHighlighterColors.DOC_COMMENT)
  val BLOCK_COMMENT: TextAttributesKey = createTextAttributesKey("RUST_BLOCK_COMMENT", DefaultLanguageHighlighterColors.BLOCK_COMMENT)
  val OPERATOR: TextAttributesKey = createTextAttributesKey("RUST_OPERATOR", DefaultLanguageHighlighterColors.OPERATION_SIGN)
  val BRACES: TextAttributesKey = createTextAttributesKey("RUST_BRACES", DefaultLanguageHighlighterColors.BRACES)
  val BRACKETS: TextAttributesKey = createTextAttributesKey("RUST_BRACKETS", DefaultLanguageHighlighterColors.BRACKETS)
  val PARENTHESES: TextAttributesKey = createTextAttributesKey("RUST_PARENTHESES", DefaultLanguageHighlighterColors.PARENTHESES)
  val COMMA: TextAttributesKey = createTextAttributesKey("RUST_COMMA", DefaultLanguageHighlighterColors.COMMA)
  val SEMICOLON: TextAttributesKey = createTextAttributesKey("RUST_SEMICOLON", DefaultLanguageHighlighterColors.SEMICOLON)
  val DOT: TextAttributesKey = createTextAttributesKey("RUST_DOT", DefaultLanguageHighlighterColors.DOT)
  val BAD_CHARACTER: TextAttributesKey = createTextAttributesKey("RUST_BAD_CHARACTER", HighlighterColors.BAD_CHARACTER)
}

class RustSyntaxHighlighter : SyntaxHighlighterBase() {
  override fun getHighlightingLexer(): Lexer = RustLexer()

  override fun getTokenHighlights(tokenType: IElementType): Array<TextAttributesKey> = when (tokenType) {
    in RustTokenTypes.KEYWORDS -> pack(RustHighlighterColors.KEYWORD)
    RustTokenTypes.PRIMITIVE_TYPE -> pack(RustHighlighterColors.PRIMITIVE_TYPE)
    RustTokenTypes.IDENTIFIER -> pack(RustHighlighterColors.IDENTIFIER)
    RustTokenTypes.LIFETIME -> pack(RustHighlighterColors.LIFETIME)
    RustTokenTypes.NUMBER -> pack(RustHighlighterColors.NUMBER)
    RustTokenTypes.STRING, RustTokenTypes.RAW_STRING, RustTokenTypes.CHAR -> pack(RustHighlighterColors.STRING)
    RustTokenTypes.LINE_COMMENT -> pack(RustHighlighterColors.LINE_COMMENT)
    RustTokenTypes.DOC_COMMENT -> pack(RustHighlighterColors.DOC_COMMENT)
    RustTokenTypes.BLOCK_COMMENT -> pack(RustHighlighterColors.BLOCK_COMMENT)
    RustTokenTypes.LBRACE, RustTokenTypes.RBRACE -> pack(RustHighlighterColors.BRACES)
    RustTokenTypes.LBRACKET, RustTokenTypes.RBRACKET -> pack(RustHighlighterColors.BRACKETS)
    RustTokenTypes.LPAREN, RustTokenTypes.RPAREN -> pack(RustHighlighterColors.PARENTHESES)
    RustTokenTypes.COMMA -> pack(RustHighlighterColors.COMMA)
    RustTokenTypes.SEMICOLON -> pack(RustHighlighterColors.SEMICOLON)
    RustTokenTypes.DOT -> pack(RustHighlighterColors.DOT)
    RustTokenTypes.OPERATOR, RustTokenTypes.COLON, RustTokenTypes.HASH -> pack(RustHighlighterColors.OPERATOR)
    TokenType.BAD_CHARACTER -> pack(RustHighlighterColors.BAD_CHARACTER)
    else -> TextAttributesKey.EMPTY_ARRAY
  }
}

class RustSyntaxHighlighterFactory : SyntaxHighlighterFactory() {
  override fun getSyntaxHighlighter(project: Project?, virtualFile: VirtualFile?): SyntaxHighlighter =
    RustSyntaxHighlighter()
}
