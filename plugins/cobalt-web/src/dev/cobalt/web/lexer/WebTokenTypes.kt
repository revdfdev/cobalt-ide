package dev.cobalt.web.lexer

import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import dev.cobalt.web.WebLanguage

class WebTokenType(debugName: String) : IElementType(debugName, WebLanguage) {
  override fun toString(): String = "WebTokenType.${super.toString()}"
}

object WebTokenTypes {
  // Comments
  val LINE_COMMENT: IElementType = WebTokenType("LINE_COMMENT")
  val DOC_COMMENT: IElementType = WebTokenType("DOC_COMMENT")
  val BLOCK_COMMENT: IElementType = WebTokenType("BLOCK_COMMENT")

  // Literals & Identifiers
  val IDENTIFIER: IElementType = WebTokenType("IDENTIFIER")
  val NUMBER: IElementType = WebTokenType("NUMBER")
  val STRING: IElementType = WebTokenType("STRING")
  val TEMPLATE_STRING: IElementType = WebTokenType("TEMPLATE_STRING")
  val REGEX: IElementType = WebTokenType("REGEX")
  val KEYWORD: IElementType = WebTokenType("KEYWORD")
  val BUILTIN_TYPE: IElementType = WebTokenType("BUILTIN_TYPE")

  // Specific keywords for parser
  val KW_IMPORT: IElementType = WebTokenType("import")
  val KW_EXPORT: IElementType = WebTokenType("export")
  val KW_FUNCTION: IElementType = WebTokenType("function")
  val KW_CLASS: IElementType = WebTokenType("class")
  val KW_INTERFACE: IElementType = WebTokenType("interface")
  val KW_TYPE: IElementType = WebTokenType("type")
  val KW_ENUM: IElementType = WebTokenType("enum")
  val KW_CONST: IElementType = WebTokenType("const")
  val KW_LET: IElementType = WebTokenType("let")
  val KW_VAR: IElementType = WebTokenType("var")

  // Punctuation & Delimiters
  val LBRACE: IElementType = WebTokenType("{")
  val RBRACE: IElementType = WebTokenType("}")
  val LBRACKET: IElementType = WebTokenType("[")
  val RBRACKET: IElementType = WebTokenType("]")
  val LPAREN: IElementType = WebTokenType("(")
  val RPAREN: IElementType = WebTokenType(")")
  val COMMA: IElementType = WebTokenType(",")
  val SEMICOLON: IElementType = WebTokenType(";")
  val COLON: IElementType = WebTokenType(":")
  val DOT: IElementType = WebTokenType(".")
  val OPERATOR: IElementType = WebTokenType("OPERATOR")

  val COMMENTS: TokenSet = TokenSet.create(LINE_COMMENT, DOC_COMMENT, BLOCK_COMMENT)
  val STRINGS: TokenSet = TokenSet.create(STRING, TEMPLATE_STRING)
  val KEYWORDS: TokenSet = TokenSet.create(
    KEYWORD, KW_IMPORT, KW_EXPORT, KW_FUNCTION, KW_CLASS, KW_INTERFACE, KW_TYPE, KW_ENUM, KW_CONST, KW_LET, KW_VAR,
  )

  val KEYWORD_MAP: Map<String, IElementType> = mapOf(
    "import" to KW_IMPORT,
    "export" to KW_EXPORT,
    "function" to KW_FUNCTION,
    "class" to KW_CLASS,
    "interface" to KW_INTERFACE,
    "type" to KW_TYPE,
    "enum" to KW_ENUM,
    "const" to KW_CONST,
    "let" to KW_LET,
    "var" to KW_VAR,
    "abstract" to KEYWORD,
    "as" to KEYWORD,
    "async" to KEYWORD,
    "await" to KEYWORD,
    "break" to KEYWORD,
    "case" to KEYWORD,
    "catch" to KEYWORD,
    "continue" to KEYWORD,
    "debugger" to KEYWORD,
    "declare" to KEYWORD,
    "default" to KEYWORD,
    "delete" to KEYWORD,
    "do" to KEYWORD,
    "else" to KEYWORD,
    "extends" to KEYWORD,
    "false" to KEYWORD,
    "finally" to KEYWORD,
    "for" to KEYWORD,
    "from" to KEYWORD,
    "get" to KEYWORD,
    "if" to KEYWORD,
    "implements" to KEYWORD,
    "in" to KEYWORD,
    "instanceof" to KEYWORD,
    "keyof" to KEYWORD,
    "namespace" to KEYWORD,
    "new" to KEYWORD,
    "null" to KEYWORD,
    "of" to KEYWORD,
    "override" to KEYWORD,
    "private" to KEYWORD,
    "protected" to KEYWORD,
    "public" to KEYWORD,
    "readonly" to KEYWORD,
    "return" to KEYWORD,
    "satisfies" to KEYWORD,
    "set" to KEYWORD,
    "static" to KEYWORD,
    "super" to KEYWORD,
    "switch" to KEYWORD,
    "this" to KEYWORD,
    "throw" to KEYWORD,
    "true" to KEYWORD,
    "try" to KEYWORD,
    "typeof" to KEYWORD,
    "undefined" to KEYWORD,
    "void" to KEYWORD,
    "while" to KEYWORD,
    "yield" to KEYWORD,
  )

  val BUILTIN_TYPES: Set<String> = setOf(
    "any", "bigint", "boolean", "never", "number", "object", "string", "symbol", "unknown",
  )
}
