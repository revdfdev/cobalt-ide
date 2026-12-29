package dev.cobalt.ocaml.highlighting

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
import dev.cobalt.ocaml.lexer.OCamlLexer
import dev.cobalt.ocaml.lexer.OCamlTokenTypes

object OCamlHighlighterColors {
  val KEYWORD: TextAttributesKey = createTextAttributesKey("OCAML_KEYWORD", DefaultLanguageHighlighterColors.KEYWORD)
  val CONSTRUCTOR: TextAttributesKey = createTextAttributesKey("OCAML_CONSTRUCTOR", DefaultLanguageHighlighterColors.CLASS_NAME)
  val IDENTIFIER: TextAttributesKey = createTextAttributesKey("OCAML_IDENTIFIER", DefaultLanguageHighlighterColors.IDENTIFIER)
  val NUMBER: TextAttributesKey = createTextAttributesKey("OCAML_NUMBER", DefaultLanguageHighlighterColors.NUMBER)
  val STRING: TextAttributesKey = createTextAttributesKey("OCAML_STRING", DefaultLanguageHighlighterColors.STRING)
  val COMMENT: TextAttributesKey = createTextAttributesKey("OCAML_COMMENT", DefaultLanguageHighlighterColors.BLOCK_COMMENT)
  val OPERATOR: TextAttributesKey = createTextAttributesKey("OCAML_OPERATOR", DefaultLanguageHighlighterColors.OPERATION_SIGN)
  val BRACES: TextAttributesKey = createTextAttributesKey("OCAML_BRACES", DefaultLanguageHighlighterColors.BRACES)
  val BRACKETS: TextAttributesKey = createTextAttributesKey("OCAML_BRACKETS", DefaultLanguageHighlighterColors.BRACKETS)
  val PARENTHESES: TextAttributesKey = createTextAttributesKey("OCAML_PARENTHESES", DefaultLanguageHighlighterColors.PARENTHESES)
  val PUNCTUATION: TextAttributesKey = createTextAttributesKey("OCAML_PUNCTUATION", DefaultLanguageHighlighterColors.COMMA)
  val BAD_CHARACTER: TextAttributesKey = createTextAttributesKey("OCAML_BAD_CHARACTER", HighlighterColors.BAD_CHARACTER)
}

class OCamlSyntaxHighlighter : SyntaxHighlighterBase() {
  override fun getHighlightingLexer(): Lexer = OCamlLexer()

  override fun getTokenHighlights(tokenType: IElementType): Array<TextAttributesKey> = when (tokenType) {
    in OCamlTokenTypes.KEYWORDS -> pack(OCamlHighlighterColors.KEYWORD)
    OCamlTokenTypes.CONSTRUCTOR -> pack(OCamlHighlighterColors.CONSTRUCTOR)
    OCamlTokenTypes.IDENTIFIER -> pack(OCamlHighlighterColors.IDENTIFIER)
    OCamlTokenTypes.NUMBER -> pack(OCamlHighlighterColors.NUMBER)
    OCamlTokenTypes.STRING, OCamlTokenTypes.CHAR -> pack(OCamlHighlighterColors.STRING)
    OCamlTokenTypes.COMMENT -> pack(OCamlHighlighterColors.COMMENT)
    OCamlTokenTypes.LBRACE, OCamlTokenTypes.RBRACE -> pack(OCamlHighlighterColors.BRACES)
    OCamlTokenTypes.LBRACKET, OCamlTokenTypes.RBRACKET -> pack(OCamlHighlighterColors.BRACKETS)
    OCamlTokenTypes.LPAREN, OCamlTokenTypes.RPAREN -> pack(OCamlHighlighterColors.PARENTHESES)
    OCamlTokenTypes.COMMA, OCamlTokenTypes.SEMICOLON, OCamlTokenTypes.DOT -> pack(OCamlHighlighterColors.PUNCTUATION)
    OCamlTokenTypes.OPERATOR, OCamlTokenTypes.COLON -> pack(OCamlHighlighterColors.OPERATOR)
    TokenType.BAD_CHARACTER -> pack(OCamlHighlighterColors.BAD_CHARACTER)
    else -> TextAttributesKey.EMPTY_ARRAY
  }
}

class OCamlSyntaxHighlighterFactory : SyntaxHighlighterFactory() {
  override fun getSyntaxHighlighter(project: Project?, virtualFile: VirtualFile?): SyntaxHighlighter =
    OCamlSyntaxHighlighter()
}
