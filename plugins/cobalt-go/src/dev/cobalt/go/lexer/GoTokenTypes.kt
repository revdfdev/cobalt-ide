package dev.cobalt.go.lexer

import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import dev.cobalt.go.GoLanguage

class GoTokenType(debugName: String) : IElementType(debugName, GoLanguage) {
  override fun toString(): String = "GoTokenType.${super.toString()}"
}

object GoTokenTypes {
  // Comments
  val LINE_COMMENT: IElementType = GoTokenType("LINE_COMMENT")
  val BLOCK_COMMENT: IElementType = GoTokenType("BLOCK_COMMENT")

  // Literals & Identifiers
  val IDENTIFIER: IElementType = GoTokenType("IDENTIFIER")
  val NUMBER: IElementType = GoTokenType("NUMBER")
  val STRING: IElementType = GoTokenType("STRING")
  val RAW_STRING: IElementType = GoTokenType("RAW_STRING")
  val RUNE: IElementType = GoTokenType("RUNE")
  val KEYWORD: IElementType = GoTokenType("KEYWORD")
  val BUILTIN: IElementType = GoTokenType("BUILTIN")

  // Specific keywords needed by the parser
  val KW_PACKAGE: IElementType = GoTokenType("package")
  val KW_IMPORT: IElementType = GoTokenType("import")
  val KW_FUNC: IElementType = GoTokenType("func")
  val KW_TYPE: IElementType = GoTokenType("type")
  val KW_STRUCT: IElementType = GoTokenType("struct")
  val KW_INTERFACE: IElementType = GoTokenType("interface")
  val KW_CONST: IElementType = GoTokenType("const")
  val KW_VAR: IElementType = GoTokenType("var")

  // Delimiters & Punctuation
  val LBRACE: IElementType = GoTokenType("{")
  val RBRACE: IElementType = GoTokenType("}")
  val LBRACKET: IElementType = GoTokenType("[")
  val RBRACKET: IElementType = GoTokenType("]")
  val LPAREN: IElementType = GoTokenType("(")
  val RPAREN: IElementType = GoTokenType(")")
  val COMMA: IElementType = GoTokenType(",")
  val SEMICOLON: IElementType = GoTokenType(";")
  val COLON: IElementType = GoTokenType(":")
  val DOT: IElementType = GoTokenType(".")
  val ELLIPSIS: IElementType = GoTokenType("...")
  val OPERATOR: IElementType = GoTokenType("OPERATOR")

  val COMMENTS: TokenSet = TokenSet.create(LINE_COMMENT, BLOCK_COMMENT)
  val STRINGS: TokenSet = TokenSet.create(STRING, RAW_STRING, RUNE)
  val KEYWORDS: TokenSet = TokenSet.create(
    KEYWORD, KW_PACKAGE, KW_IMPORT, KW_FUNC, KW_TYPE, KW_STRUCT, KW_INTERFACE, KW_CONST, KW_VAR,
  )

  val KEYWORD_MAP: Map<String, IElementType> = mapOf(
    "package" to KW_PACKAGE,
    "import" to KW_IMPORT,
    "func" to KW_FUNC,
    "type" to KW_TYPE,
    "struct" to KW_STRUCT,
    "interface" to KW_INTERFACE,
    "const" to KW_CONST,
    "var" to KW_VAR,
    "break" to KEYWORD,
    "case" to KEYWORD,
    "chan" to KEYWORD,
    "continue" to KEYWORD,
    "default" to KEYWORD,
    "defer" to KEYWORD,
    "else" to KEYWORD,
    "fallthrough" to KEYWORD,
    "for" to KEYWORD,
    "go" to KEYWORD,
    "goto" to KEYWORD,
    "if" to KEYWORD,
    "map" to KEYWORD,
    "range" to KEYWORD,
    "return" to KEYWORD,
    "select" to KEYWORD,
    "switch" to KEYWORD,
  )

  val BUILTINS: Set<String> = setOf(
    "any", "append", "bool", "byte", "cap", "clear", "close", "comparable",
    "complex", "complex64", "complex128", "copy", "delete", "error", "false",
    "float32", "float64", "imag", "int", "int8", "int16", "int32", "int64",
    "iota", "len", "make", "max", "min", "new", "nil", "panic", "print",
    "println", "real", "recover", "rune", "string", "true", "uint", "uint8",
    "uint16", "uint32", "uint64", "uintptr",
  )
}
