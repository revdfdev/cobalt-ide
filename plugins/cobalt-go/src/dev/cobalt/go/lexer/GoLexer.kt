package dev.cobalt.go.lexer

import com.intellij.lexer.LexerBase
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType

class GoLexer : LexerBase() {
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
      c == '/' && peek(1) == '/' -> lexLineComment()
      c == '/' && peek(1) == '*' -> lexBlockComment()
      c == '"' -> lexQuoted('"', GoTokenTypes.STRING)
      c == '\'' -> lexQuoted('\'', GoTokenTypes.RUNE)
      c == '`' -> lexRawString()
      c.isDigit() -> lexNumber()
      c == '.' && peek(1)?.isDigit() == true -> lexNumber()
      isIdentStart(c) -> lexIdentifier()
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

  private fun lexLineComment() {
    var i = tokenStart + 2
    while (i < bufferEnd && buffer[i] != '\n') i++
    tokenEnd = i
    tokenType = GoTokenTypes.LINE_COMMENT
  }

  private fun lexBlockComment() {
    var i = tokenStart + 2
    while (i < bufferEnd) {
      if (buffer[i] == '*' && i + 1 < bufferEnd && buffer[i + 1] == '/') {
        i += 2
        break
      }
      i++
    }
    tokenEnd = i
    tokenType = GoTokenTypes.BLOCK_COMMENT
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
      if (ch == '\n') break
      i++
    }
    tokenEnd = i
    tokenType = type
  }

  private fun lexRawString() {
    var i = tokenStart + 1
    while (i < bufferEnd) {
      if (buffer[i] == '`') {
        i++
        break
      }
      i++
    }
    tokenEnd = i
    tokenType = GoTokenTypes.RAW_STRING
  }

  private fun lexNumber() {
    var i = tokenStart
    if (buffer[i] == '0' && i + 1 < bufferEnd) {
      val next = buffer[i + 1]
      if (next == 'x' || next == 'X' || next == 'b' || next == 'B' || next == 'o' || next == 'O') {
        i += 2
        while (i < bufferEnd && (buffer[i].isLetterOrDigit() || buffer[i] == '_')) i++
        tokenEnd = i
        tokenType = GoTokenTypes.NUMBER
        return
      }
    }
    while (i < bufferEnd && (buffer[i].isDigit() || buffer[i] == '_' || buffer[i] == '.')) {
      if (buffer[i] == '.' && i + 1 < bufferEnd && buffer[i + 1] == '.') break
      i++
    }
    if (i < bufferEnd && (buffer[i] == 'e' || buffer[i] == 'E' || buffer[i] == 'p' || buffer[i] == 'P')) {
      i++
      if (i < bufferEnd && (buffer[i] == '+' || buffer[i] == '-')) i++
      while (i < bufferEnd && (buffer[i].isDigit() || buffer[i] == '_')) i++
    }
    if (i < bufferEnd && buffer[i] == 'i') i++
    tokenEnd = i
    tokenType = GoTokenTypes.NUMBER
  }

  private fun lexIdentifier() {
    var i = tokenStart + 1
    while (i < bufferEnd && isIdentPart(buffer[i])) i++
    tokenEnd = i
    val text = buffer.subSequence(tokenStart, tokenEnd).toString()
    tokenType = GoTokenTypes.KEYWORD_MAP[text]
      ?: if (text in GoTokenTypes.BUILTINS) GoTokenTypes.BUILTIN else GoTokenTypes.IDENTIFIER
  }

  private fun lexPunctuationOrOperator(c: Char) {
    val n1 = peek(1)
    val n2 = peek(2)
    when (c) {
      '{' -> single(GoTokenTypes.LBRACE)
      '}' -> single(GoTokenTypes.RBRACE)
      '[' -> single(GoTokenTypes.LBRACKET)
      ']' -> single(GoTokenTypes.RBRACKET)
      '(' -> single(GoTokenTypes.LPAREN)
      ')' -> single(GoTokenTypes.RPAREN)
      ',' -> single(GoTokenTypes.COMMA)
      ';' -> single(GoTokenTypes.SEMICOLON)
      ':' -> if (n1 == '=') multi(2, GoTokenTypes.OPERATOR) else single(GoTokenTypes.COLON)
      '.' -> if (n1 == '.' && n2 == '.') multi(3, GoTokenTypes.ELLIPSIS) else single(GoTokenTypes.DOT)
      '<', '>' -> when {
        n1 == c && n2 == '=' -> multi(3, GoTokenTypes.OPERATOR)
        n1 == c || n1 == '=' || (c == '<' && n1 == '-') -> multi(2, GoTokenTypes.OPERATOR)
        else -> single(GoTokenTypes.OPERATOR)
      }
      '&' -> when {
        n1 == '^' && n2 == '=' -> multi(3, GoTokenTypes.OPERATOR)
        n1 == '&' || n1 == '^' || n1 == '=' -> multi(2, GoTokenTypes.OPERATOR)
        else -> single(GoTokenTypes.OPERATOR)
      }
      '+', '-', '*', '/', '%', '|', '^', '=', '!' -> when {
        n1 == '=' || (n1 == c && (c == '+' || c == '-' || c == '|')) -> multi(2, GoTokenTypes.OPERATOR)
        else -> single(GoTokenTypes.OPERATOR)
      }
      '~' -> single(GoTokenTypes.OPERATOR)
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

  private fun isIdentStart(c: Char): Boolean = c == '_' || c.isLetter()
  private fun isIdentPart(c: Char): Boolean = c == '_' || c.isLetterOrDigit()
}
