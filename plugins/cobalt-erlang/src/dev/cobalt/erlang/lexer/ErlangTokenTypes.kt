package dev.cobalt.erlang.lexer

import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import dev.cobalt.erlang.ErlangLanguage

class ErlangTokenType(debugName: String) : IElementType(debugName, ErlangLanguage) {
  override fun toString(): String = "ErlangTokenType.${super.toString()}"
}

object ErlangTokenTypes {
  // Comments
  val COMMENT: IElementType = ErlangTokenType("COMMENT")

  // Literals & Identifiers
  val ATOM: IElementType = ErlangTokenType("ATOM")
  val QUOTED_ATOM: IElementType = ErlangTokenType("QUOTED_ATOM")
  val VARIABLE: IElementType = ErlangTokenType("VARIABLE")
  val MACRO: IElementType = ErlangTokenType("MACRO")
  val NUMBER: IElementType = ErlangTokenType("NUMBER")
  val STRING: IElementType = ErlangTokenType("STRING")
  val CHAR: IElementType = ErlangTokenType("CHAR")
  val KEYWORD: IElementType = ErlangTokenType("KEYWORD")

  // Block keywords for brace matching
  val KW_BEGIN: IElementType = ErlangTokenType("begin")
  val KW_CASE: IElementType = ErlangTokenType("case")
  val KW_IF: IElementType = ErlangTokenType("if")
  val KW_TRY: IElementType = ErlangTokenType("try")
  val KW_FUN: IElementType = ErlangTokenType("fun")
  val KW_RECEIVE: IElementType = ErlangTokenType("receive")
  val KW_MAYBE: IElementType = ErlangTokenType("maybe")
  val KW_END: IElementType = ErlangTokenType("end")

  // Punctuation & Delimiters
  val LBRACE: IElementType = ErlangTokenType("{")
  val RBRACE: IElementType = ErlangTokenType("}")
  val LBRACKET: IElementType = ErlangTokenType("[")
  val RBRACKET: IElementType = ErlangTokenType("]")
  val LPAREN: IElementType = ErlangTokenType("(")
  val RPAREN: IElementType = ErlangTokenType(")")
  val COMMA: IElementType = ErlangTokenType(",")
  val SEMICOLON: IElementType = ErlangTokenType(";")
  val COLON: IElementType = ErlangTokenType(":")
  val DOT: IElementType = ErlangTokenType(".")
  val MINUS: IElementType = ErlangTokenType("-")
  val ARROW: IElementType = ErlangTokenType("->")
  val OPERATOR: IElementType = ErlangTokenType("OPERATOR")

  val COMMENTS: TokenSet = TokenSet.create(COMMENT)
  val STRINGS: TokenSet = TokenSet.create(STRING, CHAR)
  val KEYWORDS: TokenSet = TokenSet.create(
    KEYWORD, KW_BEGIN, KW_CASE, KW_IF, KW_TRY, KW_FUN, KW_RECEIVE, KW_MAYBE, KW_END,
  )

  val KEYWORD_MAP: Map<String, IElementType> = mapOf(
    "begin" to KW_BEGIN,
    "case" to KW_CASE,
    "if" to KW_IF,
    "try" to KW_TRY,
    "fun" to KW_FUN,
    "receive" to KW_RECEIVE,
    "maybe" to KW_MAYBE,
    "end" to KW_END,
    "after" to KEYWORD,
    "and" to KEYWORD,
    "andalso" to KEYWORD,
    "band" to KEYWORD,
    "bnot" to KEYWORD,
    "bor" to KEYWORD,
    "bsl" to KEYWORD,
    "bsr" to KEYWORD,
    "bxor" to KEYWORD,
    "catch" to KEYWORD,
    "cond" to KEYWORD,
    "div" to KEYWORD,
    "else" to KEYWORD,
    "let" to KEYWORD,
    "not" to KEYWORD,
    "of" to KEYWORD,
    "or" to KEYWORD,
    "orelse" to KEYWORD,
    "rem" to KEYWORD,
    "when" to KEYWORD,
    "xor" to KEYWORD,
  )
}
