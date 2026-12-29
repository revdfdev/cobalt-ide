package dev.cobalt.rust.lexer

import com.intellij.lexer.LexerBase
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType

class RustLexer : LexerBase() {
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
      c == 'r' && (peek(1) == '"' || peek(1) == '#') -> lexRawString(tokenStart + 1)
      c == 'b' && peek(1) == 'r' && (peek(2) == '"' || peek(2) == '#') -> lexRawString(tokenStart + 2)
      c == 'b' && peek(1) == '"' -> lexQuoted(tokenStart + 1, '"', RustTokenTypes.STRING)
      c == 'b' && peek(1) == '\'' -> lexQuoted(tokenStart + 1, '\'', RustTokenTypes.CHAR)
      c == '"' -> lexQuoted(tokenStart, '"', RustTokenTypes.STRING)
      c == '\'' -> lexCharOrLifetime()
      c.isDigit() -> lexNumber()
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
    val n2 = peek(2)
    val isDoc = (n2 == '/' && peek(3) != '/') || n2 == '!'
    var i = tokenStart + 2
    while (i < bufferEnd && buffer[i] != '\n') i++
    tokenEnd = i
    tokenType = if (isDoc) RustTokenTypes.DOC_COMMENT else RustTokenTypes.LINE_COMMENT
  }

  private fun lexBlockComment() {
    var i = tokenStart + 2
    var depth = 1
    while (i < bufferEnd && depth > 0) {
      if (buffer[i] == '/' && i + 1 < bufferEnd && buffer[i + 1] == '*') {
        depth++
        i += 2
      } else if (buffer[i] == '*' && i + 1 < bufferEnd && buffer[i + 1] == '/') {
        depth--
        i += 2
      } else {
        i++
      }
    }
    tokenEnd = i
    tokenType = RustTokenTypes.BLOCK_COMMENT
  }

  private fun lexQuoted(start: Int, quote: Char, type: IElementType) {
    var i = start + 1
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

  private fun lexRawString(hashStart: Int) {
    var i = hashStart
    var hashes = 0
    while (i < bufferEnd && buffer[i] == '#') {
      hashes++
      i++
    }
    if (i >= bufferEnd || buffer[i] != '"') {
      lexIdentifier()
      return
    }
    i++ // opening quote
    while (i < bufferEnd) {
      if (buffer[i] == '"') {
        var matched = 0
        while (matched < hashes && i + 1 + matched < bufferEnd && buffer[i + 1 + matched] == '#') {
          matched++
        }
        if (matched == hashes) {
          i += 1 + matched
          break
        }
      }
      i++
    }
    tokenEnd = i
    tokenType = RustTokenTypes.RAW_STRING
  }

  private fun lexCharOrLifetime() {
    val n1 = peek(1)
    if (n1 == null) {
      single(TokenType.BAD_CHARACTER)
      return
    }
    if (n1 == '\\') {
      lexQuoted(tokenStart, '\'', RustTokenTypes.CHAR)
      return
    }
    if (peek(2) == '\'') {
      tokenEnd = tokenStart + 3
      tokenType = RustTokenTypes.CHAR
      return
    }
    if (isIdentStart(n1)) {
      var i = tokenStart + 2
      while (i < bufferEnd && isIdentPart(buffer[i])) i++
      tokenEnd = i
      tokenType = RustTokenTypes.LIFETIME
      return
    }
    lexQuoted(tokenStart, '\'', RustTokenTypes.CHAR)
  }

  private fun lexNumber() {
    var i = tokenStart
    if (buffer[i] == '0' && i + 1 < bufferEnd) {
      val next = buffer[i + 1]
      if (next == 'x' || next == 'b' || next == 'o') {
        i += 2
        while (i < bufferEnd && (buffer[i].isLetterOrDigit() || buffer[i] == '_')) i++
        tokenEnd = i
        tokenType = RustTokenTypes.NUMBER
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
    // Optional integer/float suffix (u32, usize, f64, etc.)
    if (i < bufferEnd && (buffer[i] == 'i' || buffer[i] == 'u' || buffer[i] == 'f')) {
      while (i < bufferEnd && buffer[i].isLetterOrDigit()) i++
    }
    tokenEnd = i
    tokenType = RustTokenTypes.NUMBER
  }

  private fun lexIdentifier() {
    var i = tokenStart + 1
    while (i < bufferEnd && isIdentPart(buffer[i])) i++
    tokenEnd = i
    val text = buffer.subSequence(tokenStart, tokenEnd).toString()
    tokenType = RustTokenTypes.KEYWORD_MAP[text]
      ?: if (text in RustTokenTypes.PRIMITIVE_TYPES) RustTokenTypes.PRIMITIVE_TYPE else RustTokenTypes.IDENTIFIER
  }

  private fun lexPunctuationOrOperator(c: Char) {
    val n1 = peek(1)
    val n2 = peek(2)
    when (c) {
      '{' -> single(RustTokenTypes.LBRACE)
      '}' -> single(RustTokenTypes.RBRACE)
      '[' -> single(RustTokenTypes.LBRACKET)
      ']' -> single(RustTokenTypes.RBRACKET)
      '(' -> single(RustTokenTypes.LPAREN)
      ')' -> single(RustTokenTypes.RPAREN)
      ',' -> single(RustTokenTypes.COMMA)
      ';' -> single(RustTokenTypes.SEMICOLON)
      '#' -> single(RustTokenTypes.HASH)
      ':' -> if (n1 == ':') multi(2, RustTokenTypes.OPERATOR) else single(RustTokenTypes.COLON)
      '.' -> when {
        n1 == '.' && (n2 == '.' || n2 == '=') -> multi(3, RustTokenTypes.OPERATOR)
        n1 == '.' -> multi(2, RustTokenTypes.OPERATOR)
        else -> single(RustTokenTypes.DOT)
      }
      '<' , '>' -> when {
        n1 == c && n2 == '=' -> multi(3, RustTokenTypes.OPERATOR)
        n1 == c || n1 == '=' -> multi(2, RustTokenTypes.OPERATOR)
        else -> single(RustTokenTypes.OPERATOR)
      }
      '-' -> if (n1 == '>' || n1 == '=') multi(2, RustTokenTypes.OPERATOR) else single(RustTokenTypes.OPERATOR)
      '=' -> if (n1 == '>' || n1 == '=') multi(2, RustTokenTypes.OPERATOR) else single(RustTokenTypes.OPERATOR)
      '&', '|' -> if (n1 == c || n1 == '=') multi(2, RustTokenTypes.OPERATOR) else single(RustTokenTypes.OPERATOR)
      '+', '*', '/', '%', '^', '!' -> if (n1 == '=') multi(2, RustTokenTypes.OPERATOR) else single(RustTokenTypes.OPERATOR)
      '?', '@', '$' -> single(RustTokenTypes.OPERATOR)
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
