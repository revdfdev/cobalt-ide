package dev.cobalt.db.ui

import com.intellij.ui.JBColor
import dev.cobalt.db.model.DbKind
import java.awt.Color
import javax.swing.SwingUtilities
import javax.swing.text.SimpleAttributeSet
import javax.swing.text.StyleConstants
import javax.swing.text.StyledDocument

/**
 * Lightweight, theme-aware Swing StyledDocument highlighter for SQL, JSON, CQL, and Redis commands.
 */
internal object QuerySyntaxStyler {
  private val SQL_KEYWORDS = Regex(
    """\b(SELECT|FROM|WHERE|AND|OR|NOT|IN|IS|NULL|AS|JOIN|LEFT|RIGHT|INNER|OUTER|FULL|ON|GROUP|BY|ORDER|ASC|DESC|LIMIT|OFFSET|INSERT|INTO|VALUES|UPDATE|SET|DELETE|CREATE|ALTER|DROP|TABLE|VIEW|INDEX|SHOW|TABLES|DATABASES|DESCRIBE|WITH|UNION|DISTINCT|COUNT|SUM|AVG|MIN|MAX|HAVING|CASE|WHEN|THEN|ELSE|END|FORMAT|PRIMARY|KEY|KEYSPACE|IF|EXISTS|TRUE|FALSE)\b""",
    RegexOption.IGNORE_CASE,
  )
  private val REDIS_COMMANDS = Regex(
    """^\s*(SCAN|HSCAN|SSCAN|ZSCAN|GET|MGET|SET|SETEX|PSETEX|DEL|UNLINK|EXISTS|TTL|PTTL|EXPIRE|TYPE|HGET|HGETALL|HSET|HDEL|HLEN|LRANGE|LPUSH|RPUSH|LLEN|SMEMBERS|SADD|SREM|SCARD|ZRANGE|ZRANGEBYSCORE|ZADD|ZREM|ZCARD|INCR|DECR|INFO|PING|SELECT|DBSIZE|CONFIG|CLIENT|QUIT)\b""",
    setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE),
  )
  private val JSON_KEY = Regex(""""(?:\\.|[^"\\])*"(?=\s*:)""")
  private val STRING_LITERAL = Regex("""'(?:''|\\.|[^'\\])*'|"(?:\\.|[^"\\])*"""")
  private val NUMBER_LITERAL = Regex("""\b-?\d+(?:\.\d+)?\b""")
  private val JSON_BOOL_NULL = Regex("""\b(true|false|null)\b""")
  private val LINE_COMMENT = Regex("""--[^\n]*|//[^\n]*""")
  private val BLOCK_COMMENT = Regex("""/\*[\s\S]*?\*/""")

  private val defaultColor = JBColor(Color(0x1F2430), Color(0xDCE4F2))
  private val keywordColor = JBColor(Color(0x1D4ED8), Color(0x6BA8FF))
  private val stringColor = JBColor(Color(0x147A4B), Color(0x8BE09C))
  private val numberColor = JBColor(Color(0xB45309), Color(0xF2B86B))
  private val keyColor = JBColor(Color(0x6D28D9), Color(0xB69BFF))
  private val commentColor = JBColor(Color(0x6E7789), Color(0x627391))

  fun apply(doc: StyledDocument, kind: DbKind?) {
    SwingUtilities.invokeLater {
      val text = runCatching { doc.getText(0, doc.length) }.getOrNull() ?: return@invokeLater
      if (text.length > 20_000) return@invokeLater

      doc.setCharacterAttributes(0, text.length, attrs(defaultColor, bold = false), true)
      when (kind) {
        DbKind.MONGODB, DbKind.TYPESENSE, DbKind.ELASTICSEARCH -> {
          colorMatches(doc, NUMBER_LITERAL, text, attrs(numberColor, bold = false))
          colorMatches(doc, JSON_BOOL_NULL, text, attrs(keywordColor, bold = true))
          colorMatches(doc, STRING_LITERAL, text, attrs(stringColor, bold = false))
          colorMatches(doc, JSON_KEY, text, attrs(keyColor, bold = false))
        }
        DbKind.REDIS -> {
          colorMatches(doc, NUMBER_LITERAL, text, attrs(numberColor, bold = false))
          colorMatches(doc, STRING_LITERAL, text, attrs(stringColor, bold = false))
          colorMatches(doc, REDIS_COMMANDS, text, attrs(keywordColor, bold = true))
        }
        else -> {
          colorMatches(doc, NUMBER_LITERAL, text, attrs(numberColor, bold = false))
          colorMatches(doc, SQL_KEYWORDS, text, attrs(keywordColor, bold = true))
          colorMatches(doc, STRING_LITERAL, text, attrs(stringColor, bold = false))
          colorMatches(doc, LINE_COMMENT, text, attrs(commentColor, bold = false))
          colorMatches(doc, BLOCK_COMMENT, text, attrs(commentColor, bold = false))
        }
      }
    }
  }

  private fun colorMatches(doc: StyledDocument, regex: Regex, text: String, style: SimpleAttributeSet) {
    for (m in regex.findAll(text)) {
      val range = m.range
      val len = range.last - range.first + 1
      if (len > 0) {
        doc.setCharacterAttributes(range.first, len, style, false)
      }
    }
  }

  private fun attrs(color: Color, bold: Boolean): SimpleAttributeSet = SimpleAttributeSet().apply {
    StyleConstants.setForeground(this, color)
    StyleConstants.setBold(this, bold)
  }
}
