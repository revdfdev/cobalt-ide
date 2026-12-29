package dev.cobalt.web.lexer

import com.intellij.lexer.LexerBase
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType

/** A `/` starts a regular expression. */
private const val EXPECT_OPERAND = 0

/** A `/` is a division. */
private const val EXPECT_OPERATOR = 1

/** The next word is a property name, also when it is a keyword. */
private const val EXPECT_PROPERTY = 2

private val KEYWORDS_BEFORE_OPERAND = setOf(
  "await", "case", "default", "delete", "do", "else", "extends", "in", "instanceof", "new", "of", "return", "throw", "typeof", "void", "yield",
)

private const val CHARS_BEFORE_OPERAND = "(,=:[!&|?{};+-*%~^>"

class WebLexer : LexerBase() {
  private var buffer: CharSequence = ""
  private var bufferEnd: Int = 0
  private var tokenStart: Int = 0
  private var tokenEnd: Int = 0
  private var tokenType: IElementType? = null
  private var tokenState: Int = EXPECT_OPERAND
  private var nextState: Int = EXPECT_OPERAND

  override fun start(buffer: CharSequence, startOffset: Int, endOffset: Int, initialState: Int) {
    this.buffer = buffer
    this.bufferEnd = endOffset
    this.tokenStart = startOffset
    this.tokenEnd = startOffset
    this.nextState = initialState
    advance()
  }

  override fun getState(): Int = tokenState
  override fun getTokenType(): IElementType? = tokenType
  override fun getTokenStart(): Int = tokenStart
  override fun getTokenEnd(): Int = tokenEnd
  override fun getBufferSequence(): CharSequence = buffer
  override fun getBufferEnd(): Int = bufferEnd

  override fun advance() {
    tokenStart = tokenEnd
    tokenState = nextState
    if (tokenStart >= bufferEnd) {
      tokenType = null
      return
    }

    val c = buffer[tokenStart]
    when {
      c.isWhitespace() -> lexWhitespace()
      c == '/' && peek(1) == '/' -> lexLineComment()
      c == '/' && peek(1) == '*' -> lexBlockComment()
      c == '/' && tokenState == EXPECT_OPERAND && lexRegex() -> Unit
      c == '"' -> lexQuoted('"', WebTokenTypes.STRING)
      c == '\'' -> lexQuoted('\'', WebTokenTypes.STRING)
      c == '`' -> lexTemplateString()
      c.isDigit() -> lexNumber()
      isIdentStart(c) -> lexIdentifier()
      else -> lexPunctuationOrOperator(c)
    }
    nextState = stateAfterToken(c)
  }

  private fun stateAfterToken(firstChar: Char): Int = when (tokenType) {
    TokenType.WHITE_SPACE, in WebTokenTypes.COMMENTS -> tokenState
    WebTokenTypes.DOT -> EXPECT_PROPERTY
    WebTokenTypes.OPERATOR -> when {
      firstChar == '?' && peek(1) == '.' -> EXPECT_PROPERTY
      // The end of `i++` is an operand. A `/` after `<` closes a JSX tag.
      firstChar == '<' || tokenEnd - tokenStart == 2 && (firstChar == '+' || firstChar == '-') -> EXPECT_OPERATOR
      else -> EXPECT_OPERAND
    }
    WebTokenTypes.COMMA, WebTokenTypes.SEMICOLON, WebTokenTypes.COLON,
    WebTokenTypes.LPAREN, WebTokenTypes.LBRACKET, WebTokenTypes.LBRACE -> EXPECT_OPERAND
    in WebTokenTypes.KEYWORDS -> {
      val isKeyword = tokenState != EXPECT_PROPERTY && buffer.subSequence(tokenStart, tokenEnd).toString() in KEYWORDS_BEFORE_OPERAND
      if (isKeyword) EXPECT_OPERAND else EXPECT_OPERATOR
    }
    else -> EXPECT_OPERATOR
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
    tokenType = WebTokenTypes.LINE_COMMENT
  }

  private fun lexBlockComment() {
    val isDoc = peek(2) == '*' && peek(3) != '/'
    var i = tokenStart + 2
    while (i < bufferEnd) {
      if (buffer[i] == '*' && i + 1 < bufferEnd && buffer[i + 1] == '/') {
        i += 2
        break
      }
      i++
    }
    tokenEnd = i
    tokenType = if (isDoc) WebTokenTypes.DOC_COMMENT else WebTokenTypes.BLOCK_COMMENT
  }

  private fun lexRegex(): Boolean {
    val end = findRegexEnd(tokenStart)
    if (end < 0) return false
    tokenEnd = end
    tokenType = WebTokenTypes.REGEX
    return true
  }

  /** Returns the offset after the flags, or -1 when the `/` at [start] does not start a complete regular expression. */
  private fun findRegexEnd(start: Int): Int {
    var i = start + 1
    var isInClass = false
    while (i < bufferEnd && buffer[i] != '\n') {
      when (buffer[i]) {
        '\\' -> if (i + 1 < bufferEnd && buffer[i + 1] != '\n') i++
        '[' -> isInClass = true
        ']' -> isInClass = false
        '/' -> if (!isInClass) {
          i++
          while (i < bufferEnd && isIdentPart(buffer[i])) i++
          return i
        }
      }
      i++
    }
    return -1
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

  private fun lexTemplateString() {
    var i = tokenStart + 1
    i = scanTemplateBody(i)
    tokenEnd = i
    tokenType = WebTokenTypes.TEMPLATE_STRING
  }

  private fun scanTemplateBody(start: Int): Int {
    var i = start
    while (i < bufferEnd) {
      val ch = buffer[i]
      if (ch == '\\' && i + 1 < bufferEnd) {
        i += 2
        continue
      }
      if (ch == '$' && i + 1 < bufferEnd && buffer[i + 1] == '{') {
        i = scanTemplateExpr(i + 2)
        continue
      }
      if (ch == '`') {
        return i + 1
      }
      i++
    }
    return i
  }

  private fun scanTemplateExpr(start: Int): Int {
    var i = start
    var depth = 1
    while (i < bufferEnd && depth > 0) {
      val ch = buffer[i]
      if (ch == '\\' && i + 1 < bufferEnd) {
        i += 2
        continue
      }
      when (ch) {
        '{' -> {
          depth++
          i++
        }
        '}' -> {
          depth--
          i++
        }
        '`' -> i = scanTemplateBody(i + 1)
        '"', '\'' -> {
          val q = ch
          i++
          while (i < bufferEnd) {
            if (buffer[i] == '\\' && i + 1 < bufferEnd) {
              i += 2
              continue
            }
            if (buffer[i] == q) {
              i++
              break
            }
            i++
          }
        }
        '/' -> {
          var previous = i - 1
          while (previous > start && buffer[previous].isWhitespace()) previous--
          val end = if (buffer[previous] in CHARS_BEFORE_OPERAND) findRegexEnd(i) else -1
          i = if (end < 0) i + 1 else end
        }
        else -> i++
      }
    }
    return i
  }

  private fun lexNumber() {
    var i = tokenStart
    if (buffer[i] == '0' && i + 1 < bufferEnd) {
      val next = buffer[i + 1]
      if (next == 'x' || next == 'X' || next == 'b' || next == 'B' || next == 'o' || next == 'O') {
        i += 2
        while (i < bufferEnd && (buffer[i].isLetterOrDigit() || buffer[i] == '_')) i++
        tokenEnd = i
        tokenType = WebTokenTypes.NUMBER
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
    if (i < bufferEnd && buffer[i] == 'n') i++ // BigInt suffix
    tokenEnd = i
    tokenType = WebTokenTypes.NUMBER
  }

  private fun lexIdentifier() {
    var i = tokenStart + 1
    while (i < bufferEnd && isIdentPart(buffer[i])) i++
    tokenEnd = i
    val text = buffer.subSequence(tokenStart, tokenEnd).toString()
    tokenType = WebTokenTypes.KEYWORD_MAP[text]
      ?: if (text in WebTokenTypes.BUILTIN_TYPES) WebTokenTypes.BUILTIN_TYPE else WebTokenTypes.IDENTIFIER
  }

  private fun lexPunctuationOrOperator(c: Char) {
    val n1 = peek(1)
    val n2 = peek(2)
    when (c) {
      '{' -> single(WebTokenTypes.LBRACE)
      '}' -> single(WebTokenTypes.RBRACE)
      '[' -> single(WebTokenTypes.LBRACKET)
      ']' -> single(WebTokenTypes.RBRACKET)
      '(' -> single(WebTokenTypes.LPAREN)
      ')' -> single(WebTokenTypes.RPAREN)
      ',' -> single(WebTokenTypes.COMMA)
      ';' -> single(WebTokenTypes.SEMICOLON)
      ':' -> single(WebTokenTypes.COLON)
      '.' -> if (n1 == '.' && n2 == '.') multi(3, WebTokenTypes.OPERATOR) else single(WebTokenTypes.DOT)
      '=' -> when {
        n1 == '=' && n2 == '=' -> multi(3, WebTokenTypes.OPERATOR)
        n1 == '=' || n1 == '>' -> multi(2, WebTokenTypes.OPERATOR)
        else -> single(WebTokenTypes.OPERATOR)
      }
      '!' -> when {
        n1 == '=' && n2 == '=' -> multi(3, WebTokenTypes.OPERATOR)
        n1 == '=' -> multi(2, WebTokenTypes.OPERATOR)
        else -> single(WebTokenTypes.OPERATOR)
      }
      '?' -> if (n1 == '?' || n1 == '.') multi(2, WebTokenTypes.OPERATOR) else single(WebTokenTypes.OPERATOR)
      '&', '|' -> if (n1 == c) multi(2, WebTokenTypes.OPERATOR) else single(WebTokenTypes.OPERATOR)
      '+', '-' -> if (n1 == c) multi(2, WebTokenTypes.OPERATOR) else single(WebTokenTypes.OPERATOR)
      '*', '/', '%', '<', '>', '^', '~' -> single(WebTokenTypes.OPERATOR)
      '@' -> single(WebTokenTypes.OPERATOR)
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

  private fun isIdentStart(c: Char): Boolean = c == '_' || c == '$' || c.isLetter()
  private fun isIdentPart(c: Char): Boolean = c == '_' || c == '$' || c.isLetterOrDigit()
}
