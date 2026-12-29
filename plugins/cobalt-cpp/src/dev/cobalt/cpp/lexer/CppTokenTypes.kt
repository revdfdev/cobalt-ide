package dev.cobalt.cpp.lexer

import com.intellij.psi.tree.IElementType
import com.intellij.psi.tree.TokenSet
import dev.cobalt.cpp.CppLanguage

class CppTokenType(debugName: String) : IElementType(debugName, CppLanguage) {
  override fun toString(): String = "CppTokenType.${super.toString()}"
}

object CppTokenTypes {
  val LINE_COMMENT: IElementType = CppTokenType("LINE_COMMENT")
  val BLOCK_COMMENT: IElementType = CppTokenType("BLOCK_COMMENT")
  val PREPROCESSOR: IElementType = CppTokenType("PREPROCESSOR")

  val IDENTIFIER: IElementType = CppTokenType("IDENTIFIER")
  val NUMBER: IElementType = CppTokenType("NUMBER")
  val STRING: IElementType = CppTokenType("STRING")
  val RAW_STRING: IElementType = CppTokenType("RAW_STRING")
  val CHAR: IElementType = CppTokenType("CHAR")
  val KEYWORD: IElementType = CppTokenType("KEYWORD")
  val PRIMITIVE_TYPE: IElementType = CppTokenType("PRIMITIVE_TYPE")

  // Structural keywords for parser
  val KW_NAMESPACE: IElementType = CppTokenType("namespace")
  val KW_CLASS: IElementType = CppTokenType("class")
  val KW_STRUCT: IElementType = CppTokenType("struct")
  val KW_ENUM: IElementType = CppTokenType("enum")
  val KW_TEMPLATE: IElementType = CppTokenType("template")

  val LBRACE: IElementType = CppTokenType("{")
  val RBRACE: IElementType = CppTokenType("}")
  val LBRACKET: IElementType = CppTokenType("[")
  val RBRACKET: IElementType = CppTokenType("]")
  val LPAREN: IElementType = CppTokenType("(")
  val RPAREN: IElementType = CppTokenType(")")
  val COMMA: IElementType = CppTokenType(",")
  val SEMICOLON: IElementType = CppTokenType(";")
  val COLON: IElementType = CppTokenType(":")
  val DOT: IElementType = CppTokenType(".")
  val OPERATOR: IElementType = CppTokenType("OPERATOR")

  val COMMENTS: TokenSet = TokenSet.create(LINE_COMMENT, BLOCK_COMMENT)
  val STRINGS: TokenSet = TokenSet.create(STRING, RAW_STRING, CHAR)
  val KEYWORDS: TokenSet = TokenSet.create(
    KEYWORD, KW_NAMESPACE, KW_CLASS, KW_STRUCT, KW_ENUM, KW_TEMPLATE,
  )

  val KEYWORD_MAP: Map<String, IElementType> = mapOf(
    "namespace" to KW_NAMESPACE,
    "class" to KW_CLASS,
    "struct" to KW_STRUCT,
    "enum" to KW_ENUM,
    "template" to KW_TEMPLATE,
    "alignas" to KEYWORD,
    "alignof" to KEYWORD,
    "asm" to KEYWORD,
    "auto" to KEYWORD,
    "break" to KEYWORD,
    "case" to KEYWORD,
    "catch" to KEYWORD,
    "co_await" to KEYWORD,
    "co_return" to KEYWORD,
    "co_yield" to KEYWORD,
    "concept" to KEYWORD,
    "const" to KEYWORD,
    "consteval" to KEYWORD,
    "constexpr" to KEYWORD,
    "constinit" to KEYWORD,
    "const_cast" to KEYWORD,
    "continue" to KEYWORD,
    "decltype" to KEYWORD,
    "default" to KEYWORD,
    "delete" to KEYWORD,
    "do" to KEYWORD,
    "dynamic_cast" to KEYWORD,
    "else" to KEYWORD,
    "explicit" to KEYWORD,
    "export" to KEYWORD,
    "extern" to KEYWORD,
    "false" to KEYWORD,
    "final" to KEYWORD,
    "for" to KEYWORD,
    "friend" to KEYWORD,
    "goto" to KEYWORD,
    "if" to KEYWORD,
    "inline" to KEYWORD,
    "mutable" to KEYWORD,
    "new" to KEYWORD,
    "noexcept" to KEYWORD,
    "nullptr" to KEYWORD,
    "operator" to KEYWORD,
    "override" to KEYWORD,
    "private" to KEYWORD,
    "protected" to KEYWORD,
    "public" to KEYWORD,
    "register" to KEYWORD,
    "reinterpret_cast" to KEYWORD,
    "requires" to KEYWORD,
    "restrict" to KEYWORD,
    "return" to KEYWORD,
    "sizeof" to KEYWORD,
    "static" to KEYWORD,
    "static_assert" to KEYWORD,
    "static_cast" to KEYWORD,
    "switch" to KEYWORD,
    "this" to KEYWORD,
    "thread_local" to KEYWORD,
    "throw" to KEYWORD,
    "true" to KEYWORD,
    "try" to KEYWORD,
    "typedef" to KEYWORD,
    "typeid" to KEYWORD,
    "typename" to KEYWORD,
    "union" to KEYWORD,
    "using" to KEYWORD,
    "virtual" to KEYWORD,
    "volatile" to KEYWORD,
    "while" to KEYWORD,
  )

  val PRIMITIVE_TYPES: Set<String> = setOf(
    "bool", "char", "char8_t", "char16_t", "char32_t", "double", "float", "int",
    "int8_t", "int16_t", "int32_t", "int64_t", "long", "ptrdiff_t", "short",
    "signed", "size_t", "ssize_t", "uint8_t", "uint16_t", "uint32_t", "uint64_t",
    "unsigned", "void", "wchar_t",
  )
}
