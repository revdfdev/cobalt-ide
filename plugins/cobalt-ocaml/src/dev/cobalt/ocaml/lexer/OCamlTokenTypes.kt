package dev.cobalt.ocaml.lexer

import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import dev.cobalt.ocaml.OCamlLanguage

class OCamlTokenType(debugName: String) : IElementType(debugName, OCamlLanguage) {
  override fun toString(): String = "OCamlTokenType.${super.toString()}"
}

object OCamlTokenTypes {
  val COMMENT: IElementType = OCamlTokenType("COMMENT")
  val IDENTIFIER: IElementType = OCamlTokenType("IDENTIFIER")
  val CONSTRUCTOR: IElementType = OCamlTokenType("CONSTRUCTOR")
  val NUMBER: IElementType = OCamlTokenType("NUMBER")
  val STRING: IElementType = OCamlTokenType("STRING")
  val CHAR: IElementType = OCamlTokenType("CHAR")
  val KEYWORD: IElementType = OCamlTokenType("KEYWORD")

  // Structural keywords for parser & brace matching
  val KW_LET: IElementType = OCamlTokenType("let")
  val KW_TYPE: IElementType = OCamlTokenType("type")
  val KW_MODULE: IElementType = OCamlTokenType("module")
  val KW_OPEN: IElementType = OCamlTokenType("open")
  val KW_STRUCT: IElementType = OCamlTokenType("struct")
  val KW_SIG: IElementType = OCamlTokenType("sig")
  val KW_BEGIN: IElementType = OCamlTokenType("begin")
  val KW_END: IElementType = OCamlTokenType("end")

  val LBRACE: IElementType = OCamlTokenType("{")
  val RBRACE: IElementType = OCamlTokenType("}")
  val LBRACKET: IElementType = OCamlTokenType("[")
  val RBRACKET: IElementType = OCamlTokenType("]")
  val LPAREN: IElementType = OCamlTokenType("(")
  val RPAREN: IElementType = OCamlTokenType(")")
  val COMMA: IElementType = OCamlTokenType(",")
  val SEMICOLON: IElementType = OCamlTokenType(";")
  val COLON: IElementType = OCamlTokenType(":")
  val DOT: IElementType = OCamlTokenType(".")
  val OPERATOR: IElementType = OCamlTokenType("OPERATOR")

  val COMMENTS: TokenSet = TokenSet.create(COMMENT)
  val STRINGS: TokenSet = TokenSet.create(STRING, CHAR)
  val KEYWORDS: TokenSet = TokenSet.create(
    KEYWORD, KW_LET, KW_TYPE, KW_MODULE, KW_OPEN, KW_STRUCT, KW_SIG, KW_BEGIN, KW_END,
  )

  val KEYWORD_MAP: Map<String, IElementType> = mapOf(
    "let" to KW_LET,
    "type" to KW_TYPE,
    "module" to KW_MODULE,
    "open" to KW_OPEN,
    "struct" to KW_STRUCT,
    "sig" to KW_SIG,
    "begin" to KW_BEGIN,
    "end" to KW_END,
    "and" to KEYWORD,
    "as" to KEYWORD,
    "assert" to KEYWORD,
    "asr" to KEYWORD,
    "class" to KEYWORD,
    "constraint" to KEYWORD,
    "do" to KEYWORD,
    "done" to KEYWORD,
    "downto" to KEYWORD,
    "else" to KEYWORD,
    "exception" to KEYWORD,
    "external" to KEYWORD,
    "false" to KEYWORD,
    "for" to KEYWORD,
    "fun" to KEYWORD,
    "function" to KEYWORD,
    "functor" to KEYWORD,
    "if" to KEYWORD,
    "in" to KEYWORD,
    "include" to KEYWORD,
    "inherit" to KEYWORD,
    "initializer" to KEYWORD,
    "land" to KEYWORD,
    "lazy" to KEYWORD,
    "lor" to KEYWORD,
    "lsl" to KEYWORD,
    "lsr" to KEYWORD,
    "lxor" to KEYWORD,
    "match" to KEYWORD,
    "method" to KEYWORD,
    "mod" to KEYWORD,
    "mutable" to KEYWORD,
    "new" to KEYWORD,
    "nonrec" to KEYWORD,
    "object" to KEYWORD,
    "of" to KEYWORD,
    "or" to KEYWORD,
    "private" to KEYWORD,
    "rec" to KEYWORD,
    "then" to KEYWORD,
    "to" to KEYWORD,
    "true" to KEYWORD,
    "try" to KEYWORD,
    "val" to KEYWORD,
    "virtual" to KEYWORD,
    "when" to KEYWORD,
    "while" to KEYWORD,
    "with" to KEYWORD,
  )
}
