package dev.cobalt.erlang.lexer

import com.intellij.lexer.LexerBase
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType

class ErlangLexer : LexerBase() {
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
      c == '%' -> lexComment()
      c == '"' -> lexQuoted('"', ErlangTokenTypes.STRING)
      c == '\'' -> lexQuoted('\'', ErlangTokenTypes.QUOTED_ATOM)
      c == '$' -> lexCharLiteral()
      c == '?' -> lexMacro()
      c.isDigit() -> lexNumber()
      c.isUpperCase() || c == '_' -> lexVariable()
      c.isLowerCase() -> lexAtomOrKeyword()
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

  private fun lexComment() {
    var i = tokenStart + 1
    while (i < bufferEnd && buffer[i] != '\n') i++
    tokenEnd = i
    tokenType = ErlangTokenTypes.COMMENT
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

  private fun lexCharLiteral() {
    var i = tokenStart + 1
    if (i < bufferEnd) {
      if (buffer[i] == '\\' && i + 1 < bufferEnd) {
        i += 2
        if (i < bufferEnd && buffer[i - 1] == 'x') {
          while (i < bufferEnd && isHexDigit(buffer[i])) i++
        }
      } else {
        i++
      }
    }
    tokenEnd = i
    tokenType = ErlangTokenTypes.CHAR
  }

  private fun lexMacro() {
    var i = tokenStart + 1
    if (i < bufferEnd && buffer[i] == '?') i++ // ??Stringify
    while (i < bufferEnd && isIdentPart(buffer[i])) i++
    tokenEnd = i
    tokenType = if (i > tokenStart + 1) ErlangTokenTypes.MACRO else ErlangTokenTypes.OPERATOR
  }

  private fun lexNumber() {
    var i = tokenStart
    while (i < bufferEnd && (buffer[i].isDigit() || buffer[i] == '_')) i++
    if (i < bufferEnd && buffer[i] == '#') {
      // Based integer like 16#FF or 2#1010
      i++
      while (i < bufferEnd && (buffer[i].isLetterOrDigit() || buffer[i] == '_')) i++
      tokenEnd = i
      tokenType = ErlangTokenTypes.NUMBER
      return
    }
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
    tokenType = ErlangTokenTypes.NUMBER
  }

  private fun lexVariable() {
    var i = tokenStart + 1
    while (i < bufferEnd && isIdentPart(buffer[i])) i++
    tokenEnd = i
    tokenType = ErlangTokenTypes.VARIABLE
  }

  private fun lexAtomOrKeyword() {
    var i = tokenStart + 1
    while (i < bufferEnd && isIdentPart(buffer[i])) i++
    tokenEnd = i
    val text = buffer.subSequence(tokenStart, tokenEnd).toString()
    tokenType = ErlangTokenTypes.KEYWORD_MAP[text] ?: ErlangTokenTypes.ATOM
  }

  private fun lexPunctuationOrOperator(c: Char) {
    val n1 = peek(1)
    val n2 = peek(2)
    when (c) {
      '{' -> single(ErlangTokenTypes.LBRACE)
      '}' -> single(ErlangTokenTypes.RBRACE)
      '[' -> single(ErlangTokenTypes.LBRACKET)
      ']' -> single(ErlangTokenTypes.RBRACKET)
      '(' -> single(ErlangTokenTypes.LPAREN)
      ')' -> single(ErlangTokenTypes.RPAREN)
      ',' -> single(ErlangTokenTypes.COMMA)
      ';' -> single(ErlangTokenTypes.SEMICOLON)
      '.' -> single(ErlangTokenTypes.DOT)
      ':' -> if (n1 == '=' || n1 == ':') multi(2, ErlangTokenTypes.OPERATOR) else single(ErlangTokenTypes.COLON)
      '-' -> when (n1) {
        '>' -> multi(2, ErlangTokenTypes.ARROW)
        '-' -> multi(2, ErlangTokenTypes.OPERATOR)
        else -> single(ErlangTokenTypes.MINUS)
      }
      '=' -> when {
        (n1 == ':' || n1 == '/') && n2 == '=' -> multi(3, ErlangTokenTypes.OPERATOR)
        n1 == '=' || n1 == '<' || n1 == '>' -> multi(2, ErlangTokenTypes.OPERATOR)
        else -> single(ErlangTokenTypes.OPERATOR)
      }
      '<' -> if (n1 == '-' || n1 == '=' || n1 == '<') multi(2, ErlangTokenTypes.OPERATOR) else single(ErlangTokenTypes.OPERATOR)
      '>' -> if (n1 == '=' || n1 == '>') multi(2, ErlangTokenTypes.OPERATOR) else single(ErlangTokenTypes.OPERATOR)
      '/' -> if (n1 == '=') multi(2, ErlangTokenTypes.OPERATOR) else single(ErlangTokenTypes.OPERATOR)
      '+' -> if (n1 == '+') multi(2, ErlangTokenTypes.OPERATOR) else single(ErlangTokenTypes.OPERATOR)
      '|' -> if (n1 == '|') multi(2, ErlangTokenTypes.OPERATOR) else single(ErlangTokenTypes.OPERATOR)
      '*', '!', '#', '&', '~' -> single(ErlangTokenTypes.OPERATOR)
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

  private fun isIdentPart(c: Char): Boolean = c == '_' || c == '@' || c.isLetterOrDigit()
  private fun isHexDigit(c: Char): Boolean = c.isDigit() || c in 'a'..'f' || c in 'A'..'F'
}
