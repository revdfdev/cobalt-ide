package dev.cobalt.cpp.lexer

import com.intellij.lexer.LexerBase
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType

class CppLexer : LexerBase() {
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
      c == '#' -> lexPreprocessor()
      c == 'R' && peek(1) == '"' -> lexRawString()
      c == '"' -> lexQuoted('"', CppTokenTypes.STRING)
      c == '\'' -> lexQuoted('\'', CppTokenTypes.CHAR)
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
    var i = tokenStart + 2
    while (i < bufferEnd && buffer[i] != '\n') i++
    tokenEnd = i
    tokenType = CppTokenTypes.LINE_COMMENT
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
    tokenType = CppTokenTypes.BLOCK_COMMENT
  }

  private fun lexPreprocessor() {
    var i = tokenStart + 1
    while (i < bufferEnd) {
      if (buffer[i] == '\\' && i + 1 < bufferEnd && buffer[i + 1] == '\n') {
        i += 2
        continue
      }
      if (buffer[i] == '\n') break
      i++
    }
    tokenEnd = i
    tokenType = CppTokenTypes.PREPROCESSOR
  }

  private fun lexQuoted(quote: Char, type: IElementType) {
    var i = tokenStart + 1
    while (i < bufferEnd) {
      val ch = buffer[i]
      if (ch == '\\' && i + 1 < bufferEnd) {
        i += 2
        continue
      }
      if (ch == quote || ch == '\n') {
        if (ch == quote) i++
        break
      }
      i++
    }
    tokenEnd = i
    tokenType = type
  }

  private fun lexRawString() {
    var i = tokenStart + 2 // skip R"
    val delimStart = i
    while (i < bufferEnd && buffer[i] != '(' && buffer[i] != '\n') i++
    if (i >= bufferEnd || buffer[i] != '(') {
      lexIdentifier()
      return
    }
    val delim = buffer.subSequence(delimStart, i).toString()
    val closing = ")$delim\""
    i++ // skip '('
    while (i < bufferEnd) {
      if (buffer[i] == ')' && i + closing.length <= bufferEnd &&
        buffer.subSequence(i, i + closing.length).toString() == closing
      ) {
        i += closing.length
        break
      }
      i++
    }
    tokenEnd = i
    tokenType = CppTokenTypes.RAW_STRING
  }

  private fun lexNumber() {
    var i = tokenStart
    if (buffer[i] == '0' && i + 1 < bufferEnd) {
      val next = buffer[i + 1]
      if (next == 'x' || next == 'X' || next == 'b' || next == 'B') {
        i += 2
        while (i < bufferEnd && (buffer[i].isLetterOrDigit() || buffer[i] == '\'')) i++
        tokenEnd = i
        tokenType = CppTokenTypes.NUMBER
        return
      }
    }
    while (i < bufferEnd && (buffer[i].isDigit() || buffer[i] == '\'')) i++
    if (i < bufferEnd && buffer[i] == '.' && i + 1 < bufferEnd && buffer[i + 1].isDigit()) {
      i++
      while (i < bufferEnd && (buffer[i].isDigit() || buffer[i] == '\'')) i++
    }
    if (i < bufferEnd && (buffer[i] == 'e' || buffer[i] == 'E' || buffer[i] == 'p' || buffer[i] == 'P')) {
      i++
      if (i < bufferEnd && (buffer[i] == '+' || buffer[i] == '-')) i++
      while (i < bufferEnd && (buffer[i].isDigit() || buffer[i] == '\'')) i++
    }
    while (i < bufferEnd && buffer[i].isLetter()) i++ // u, ul, ull, f, z, etc.
    tokenEnd = i
    tokenType = CppTokenTypes.NUMBER
  }

  private fun lexIdentifier() {
    var i = tokenStart + 1
    while (i < bufferEnd && isIdentPart(buffer[i])) i++
    tokenEnd = i
    val text = buffer.subSequence(tokenStart, tokenEnd).toString()
    tokenType = CppTokenTypes.KEYWORD_MAP[text]
      ?: if (text in CppTokenTypes.PRIMITIVE_TYPES) CppTokenTypes.PRIMITIVE_TYPE else CppTokenTypes.IDENTIFIER
  }

  private fun lexPunctuationOrOperator(c: Char) {
    val n1 = peek(1)
    val n2 = peek(2)
    when (c) {
      '{' -> single(CppTokenTypes.LBRACE)
      '}' -> single(CppTokenTypes.RBRACE)
      '[' -> single(CppTokenTypes.LBRACKET)
      ']' -> single(CppTokenTypes.RBRACKET)
      '(' -> single(CppTokenTypes.LPAREN)
      ')' -> single(CppTokenTypes.RPAREN)
      ',' -> single(CppTokenTypes.COMMA)
      ';' -> single(CppTokenTypes.SEMICOLON)
      ':' -> if (n1 == ':') multi(2, CppTokenTypes.OPERATOR) else single(CppTokenTypes.COLON)
      '.' -> if (n1 == '.' && n2 == '.') multi(3, CppTokenTypes.OPERATOR) else single(CppTokenTypes.DOT)
      '-' -> if (n1 == '>' || n1 == '-' || n1 == '=') multi(2, CppTokenTypes.OPERATOR) else single(CppTokenTypes.OPERATOR)
      '<', '>' -> when {
        n1 == c && n2 == '=' -> multi(3, CppTokenTypes.OPERATOR)
        c == '<' && n1 == '=' && n2 == '>' -> multi(3, CppTokenTypes.OPERATOR) // <=>
        n1 == c || n1 == '=' -> multi(2, CppTokenTypes.OPERATOR)
        else -> single(CppTokenTypes.OPERATOR)
      }
      '&', '|', '+' -> if (n1 == c || n1 == '=') multi(2, CppTokenTypes.OPERATOR) else single(CppTokenTypes.OPERATOR)
      '=', '!', '*', '/', '%', '^' -> if (n1 == '=') multi(2, CppTokenTypes.OPERATOR) else single(CppTokenTypes.OPERATOR)
      '~', '?' -> single(CppTokenTypes.OPERATOR)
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
