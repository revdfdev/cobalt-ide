package dev.cobalt.ocaml.lexer

import com.intellij.lexer.LexerBase
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType

class OCamlLexer : LexerBase() {
  private var buffer: CharSequence = ""
  private var bufferEnd: Int = 0
  private var tokenStart: Int = 0
  private var tokenEnd: Int = 0
  private var tokenType: IElementType? = null

  override fun start(buffer: CharSequence, startOffset: Int, endOffset: Int, initialState: Int) {
    this.buffer = buffer
    this.bufferEnd = endOffset
    this.tokenStart = startOffset
    this.tokenEnd = startOffset
    advance()
  }

  override fun getState(): Int = 0
  override fun getTokenType(): IElementType? = tokenType
  override fun getTokenStart(): Int = tokenStart
  override fun getTokenEnd(): Int = tokenEnd
  override fun getBufferSequence(): CharSequence = buffer
  override fun getBufferEnd(): Int = bufferEnd

  override fun advance() {
    tokenStart = tokenEnd
    if (tokenStart >= bufferEnd) {
      tokenType = null
      return
    }

    val c = buffer[tokenStart]
    when {
      c.isWhitespace() -> lexWhitespace()
      c == '(' && peek(1) == '*' -> lexNestedComment()
      c == '"' -> lexQuoted('"', OCamlTokenTypes.STRING)
      c == '\'' -> lexCharOrTypeVar()
      c.isDigit() -> lexNumber()
      c.isUpperCase() -> lexIdentifier(OCamlTokenTypes.CONSTRUCTOR)
      c.isLowerCase() || c == '_' -> lexIdentifier(null)
      else -> lexPunctuationOrOperator(c)
    }
  }

  private fun peek(offset: Int): Char? {
    val idx = tokenStart + offset
    return if (idx < bufferEnd) buffer[idx] else null
  }

  private fun lexWhitespace() {
    var i = tokenStart + 1
    while (i < bufferEnd && buffer[i].isWhitespace()) i++
    tokenEnd = i
    tokenType = TokenType.WHITE_SPACE
  }

  private fun lexNestedComment() {
    var i = tokenStart + 2
    var depth = 1
    while (i < bufferEnd && depth > 0) {
      if (buffer[i] == '(' && i + 1 < bufferEnd && buffer[i + 1] == '*') {
        depth++
        i += 2
      } else if (buffer[i] == '*' && i + 1 < bufferEnd && buffer[i + 1] == ')') {
        depth--
        i += 2
      } else {
        i++
      }
    }
    tokenEnd = i
    tokenType = OCamlTokenTypes.COMMENT
  }

  private fun lexQuoted(quote: Char, type: IElementType) {
    var i = tokenStart + 1
    while (i < bufferEnd) {
      val ch = buffer[i]
      if (ch == '\\' && i + 1 < bufferEnd) {
        i += 2
        continue
      }
      if (ch == quote) {
        i++
        break
      }
      i++
    }
    tokenEnd = i
    tokenType = type
  }

  private fun lexCharOrTypeVar() {
    if (peek(1) == '\\' || peek(2) == '\'') {
      lexQuoted('\'', OCamlTokenTypes.CHAR)
      return
    }
    var i = tokenStart + 1
    while (i < bufferEnd && isIdentPart(buffer[i])) i++
    tokenEnd = i
    tokenType = if (i > tokenStart + 1) OCamlTokenTypes.IDENTIFIER else OCamlTokenTypes.OPERATOR
  }

  private fun lexNumber() {
    var i = tokenStart
    if (buffer[i] == '0' && i + 1 < bufferEnd) {
      val next = buffer[i + 1]
      if (next == 'x' || next == 'X' || next == 'b' || next == 'B' || next == 'o' || next == 'O') {
        i += 2
        while (i < bufferEnd && (buffer[i].isLetterOrDigit() || buffer[i] == '_')) i++
        tokenEnd = i
        tokenType = OCamlTokenTypes.NUMBER
        return
      }
    }
    while (i < bufferEnd && (buffer[i].isDigit() || buffer[i] == '_')) i++
    if (i < bufferEnd && buffer[i] == '.' && i + 1 < bufferEnd && buffer[i + 1].isDigit()) {
      i++
      while (i < bufferEnd && (buffer[i].isDigit() || buffer[i] == '_')) i++
    }
    if (i < bufferEnd && (buffer[i] == 'e' || buffer[i] == 'E')) {
      i++
      if (i < bufferEnd && (buffer[i] == '+' || buffer[i] == '-')) i++
      while (i < bufferEnd && (buffer[i].isDigit() || buffer[i] == '_')) i++
    }
    tokenEnd = i
    tokenType = OCamlTokenTypes.NUMBER
  }

  private fun lexIdentifier(forcedType: IElementType?) {
    var i = tokenStart + 1
    while (i < bufferEnd && isIdentPart(buffer[i])) i++
    tokenEnd = i
    if (forcedType != null) {
      tokenType = forcedType
      return
    }
    val text = buffer.subSequence(tokenStart, tokenEnd).toString()
    tokenType = OCamlTokenTypes.KEYWORD_MAP[text] ?: OCamlTokenTypes.IDENTIFIER
  }

  private fun lexPunctuationOrOperator(c: Char) {
    val n1 = peek(1)
    when (c) {
      '{' -> single(OCamlTokenTypes.LBRACE)
      '}' -> single(OCamlTokenTypes.RBRACE)
      '[' -> single(OCamlTokenTypes.LBRACKET)
      ']' -> single(OCamlTokenTypes.RBRACKET)
      '(' -> single(OCamlTokenTypes.LPAREN)
      ')' -> single(OCamlTokenTypes.RPAREN)
      ',' -> single(OCamlTokenTypes.COMMA)
      ';' -> if (n1 == ';') multi(2, OCamlTokenTypes.SEMICOLON) else single(OCamlTokenTypes.SEMICOLON)
      ':' -> if (n1 == '=' || n1 == ':') multi(2, OCamlTokenTypes.OPERATOR) else single(OCamlTokenTypes.COLON)
      '.' -> single(OCamlTokenTypes.DOT)
      '-' -> if (n1 == '>' || n1 == '.') multi(2, OCamlTokenTypes.OPERATOR) else single(OCamlTokenTypes.OPERATOR)
      '|' -> if (n1 == '>' || n1 == '|') multi(2, OCamlTokenTypes.OPERATOR) else single(OCamlTokenTypes.OPERATOR)
      '<', '>' -> if (n1 == '=' || n1 == '>') multi(2, OCamlTokenTypes.OPERATOR) else single(OCamlTokenTypes.OPERATOR)
      '=', '+', '*', '/', '^', '@', '&', '!', '~', '#', '?' -> single(OCamlTokenTypes.OPERATOR)
      else -> single(TokenType.BAD_CHARACTER)
    }
  }

  private fun single(type: IElementType) {
    tokenEnd = tokenStart + 1
    tokenType = type
  }

  private fun multi(len: Int, type: IElementType) {
    tokenEnd = tokenStart + len
    tokenType = type
  }

  private fun isIdentPart(c: Char): Boolean = c == '_' || c == '\'' || c.isLetterOrDigit()
}
