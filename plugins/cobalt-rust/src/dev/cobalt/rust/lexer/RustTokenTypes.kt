package dev.cobalt.rust.lexer

import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import dev.cobalt.rust.RustLanguage

class RustTokenType(debugName: String) : IElementType(debugName, RustLanguage) {
  override fun toString(): String = "RustTokenType.${super.toString()}"
}

object RustTokenTypes {
  // Comments
  val LINE_COMMENT: IElementType = RustTokenType("LINE_COMMENT")
  val DOC_COMMENT: IElementType = RustTokenType("DOC_COMMENT")
  val BLOCK_COMMENT: IElementType = RustTokenType("BLOCK_COMMENT")

  // Literals & Identifiers
  val IDENTIFIER: IElementType = RustTokenType("IDENTIFIER")
  val LIFETIME: IElementType = RustTokenType("LIFETIME")
  val NUMBER: IElementType = RustTokenType("NUMBER")
  val STRING: IElementType = RustTokenType("STRING")
  val RAW_STRING: IElementType = RustTokenType("RAW_STRING")
  val CHAR: IElementType = RustTokenType("CHAR")
  val KEYWORD: IElementType = RustTokenType("KEYWORD")
  val PRIMITIVE_TYPE: IElementType = RustTokenType("PRIMITIVE_TYPE")

  // Specific keywords needed by the parser
  val KW_FN: IElementType = RustTokenType("fn")
  val KW_STRUCT: IElementType = RustTokenType("struct")
  val KW_ENUM: IElementType = RustTokenType("enum")
  val KW_TRAIT: IElementType = RustTokenType("trait")
  val KW_IMPL: IElementType = RustTokenType("impl")
  val KW_MOD: IElementType = RustTokenType("mod")
  val KW_USE: IElementType = RustTokenType("use")
  val KW_TYPE: IElementType = RustTokenType("type")
  val KW_CONST: IElementType = RustTokenType("const")
  val KW_STATIC: IElementType = RustTokenType("static")

  // Delimiters & Punctuation
  val LBRACE: IElementType = RustTokenType("{")
  val RBRACE: IElementType = RustTokenType("}")
  val LBRACKET: IElementType = RustTokenType("[")
  val RBRACKET: IElementType = RustTokenType("]")
  val LPAREN: IElementType = RustTokenType("(")
  val RPAREN: IElementType = RustTokenType(")")
  val COMMA: IElementType = RustTokenType(",")
  val SEMICOLON: IElementType = RustTokenType(";")
  val COLON: IElementType = RustTokenType(":")
  val DOT: IElementType = RustTokenType(".")
  val HASH: IElementType = RustTokenType("#")
  val OPERATOR: IElementType = RustTokenType("OPERATOR")

  val COMMENTS: TokenSet = TokenSet.create(LINE_COMMENT, DOC_COMMENT, BLOCK_COMMENT)
  val STRINGS: TokenSet = TokenSet.create(STRING, RAW_STRING, CHAR)
  val KEYWORDS: TokenSet = TokenSet.create(
    KEYWORD, KW_FN, KW_STRUCT, KW_ENUM, KW_TRAIT, KW_IMPL, KW_MOD, KW_USE, KW_TYPE, KW_CONST, KW_STATIC,
  )

  val KEYWORD_MAP: Map<String, IElementType> = mapOf(
    "fn" to KW_FN,
    "struct" to KW_STRUCT,
    "enum" to KW_ENUM,
    "trait" to KW_TRAIT,
    "impl" to KW_IMPL,
    "mod" to KW_MOD,
    "use" to KW_USE,
    "type" to KW_TYPE,
    "const" to KW_CONST,
    "static" to KW_STATIC,
    "as" to KEYWORD,
    "async" to KEYWORD,
    "await" to KEYWORD,
    "break" to KEYWORD,
    "continue" to KEYWORD,
    "crate" to KEYWORD,
    "dyn" to KEYWORD,
    "else" to KEYWORD,
    "extern" to KEYWORD,
    "false" to KEYWORD,
    "for" to KEYWORD,
    "if" to KEYWORD,
    "in" to KEYWORD,
    "let" to KEYWORD,
    "loop" to KEYWORD,
    "match" to KEYWORD,
    "move" to KEYWORD,
    "mut" to KEYWORD,
    "pub" to KEYWORD,
    "ref" to KEYWORD,
    "return" to KEYWORD,
    "self" to KEYWORD,
    "Self" to KEYWORD,
    "super" to KEYWORD,
    "true" to KEYWORD,
    "union" to KEYWORD,
    "unsafe" to KEYWORD,
    "where" to KEYWORD,
    "while" to KEYWORD,
  )

  val PRIMITIVE_TYPES: Set<String> = setOf(
    "bool", "char", "f32", "f64", "i8", "i16", "i32", "i64", "i128", "isize",
    "str", "u8", "u16", "u32", "u64", "u128", "usize",
  )
}
