package dev.cobalt.vscode.exthost

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import java.util.regex.PatternSyntaxException

private val TOKEN = Regex("""\s*(\|\||&&|===|!==|==|!=|=~|<=|>=|<|>|!|\(|\)|'[^']*'|/(?:[^/\\]|\\.)+/[a-z]*|[^\s()!=<>&|~']+)""")

/**
 * The `when` clause of VS Code. It tells if a view, a menu item or a key binding is available.
 * As in VS Code, a clause with a syntax error counts as no clause.
 */
internal class WhenClause private constructor(private val condition: Condition) {
  fun matches(context: (String) -> JsonElement?): Boolean = condition.matches(context)

  companion object {
    private val ALWAYS = WhenClause { true }

    fun parse(text: String?): WhenClause {
      if (text.isNullOrBlank()) return ALWAYS
      return try {
        WhenClause(Parser(tokens(text)).parseAll())
      }
      catch (_: ClauseSyntaxException) {
        ALWAYS
      }
      catch (_: PatternSyntaxException) {
        ALWAYS
      }
    }

    private fun tokens(text: String): List<String> {
      val clause = text.trim()
      val result = mutableListOf<String>()
      var offset = 0
      while (offset < clause.length) {
        val match = TOKEN.matchAt(clause, offset) ?: throw ClauseSyntaxException()
        result.add(match.groupValues[1])
        offset = match.range.last + 1
      }
      return result
    }
  }
}

private class ClauseSyntaxException : Exception()

private fun interface Condition {
  fun matches(context: (String) -> JsonElement?): Boolean
}

private class Parser(private val tokens: List<String>) {
  private var position = 0

  fun parseAll(): Condition {
    val condition = parseOr()
    if (position != tokens.size) throw ClauseSyntaxException()
    return condition
  }

  private fun parseOr(): Condition {
    val alternatives = mutableListOf(parseAnd())
    while (accept("||")) alternatives.add(parseAnd())
    return Condition { context -> alternatives.any { it.matches(context) } }
  }

  private fun parseAnd(): Condition {
    val conditions = mutableListOf(parseTerm())
    while (accept("&&")) conditions.add(parseTerm())
    return Condition { context -> conditions.all { it.matches(context) } }
  }

  private fun parseTerm(): Condition {
    if (accept("!")) {
      val negated = parseTerm()
      return Condition { context -> !negated.matches(context) }
    }
    if (accept("(")) {
      val inner = parseOr()
      if (!accept(")")) throw ClauseSyntaxException()
      return inner
    }
    val key = next()
    if (key == "true") return Condition { true }
    if (key == "false") return Condition { false }
    return when (val operator = tokens.getOrNull(position)) {
      "==", "===" -> comparison { value, expected -> isEqual(value, expected) }(key)
      "!=", "!==" -> comparison { value, expected -> !isEqual(value, expected) }(key)
      "<", "<=", ">", ">=" -> comparison { value, expected -> compares(operator, value, expected) }(key)
      "=~" -> {
        position++
        val pattern = regex(next())
        Condition { context -> pattern.containsMatchIn(text(context(key))) }
      }
      "in" -> {
        position++
        membership(key, next())
      }
      "not" -> {
        position++
        if (!accept("in")) throw ClauseSyntaxException()
        val member = membership(key, next())
        Condition { context -> !member.matches(context) }
      }
      else -> Condition { context -> isTruthy(context(key)) }
    }
  }

  private fun comparison(compare: (JsonElement?, String) -> Boolean): (String) -> Condition {
    position++
    val expected = next().removeSurrounding("'")
    return { key -> Condition { context -> compare(context(key), expected) } }
  }

  private fun membership(key: String, collection: String) = Condition { context ->
    val name = text(context(key))
    when (val values = context(collection)) {
      is JsonArray -> values.any { text(it) == name }
      is JsonObject -> values.has(name)
      else -> false
    }
  }

  private fun regex(token: String): Regex {
    if (!token.startsWith('/')) throw ClauseSyntaxException()
    val end = token.lastIndexOf('/')
    return Regex(token.substring(1, end), if ('i' in token.substring(end + 1)) setOf(RegexOption.IGNORE_CASE) else emptySet())
  }

  private fun accept(token: String): Boolean {
    if (tokens.getOrNull(position) != token) return false
    position++
    return true
  }

  private fun next(): String = tokens.getOrNull(position++) ?: throw ClauseSyntaxException()
}

/** VS Code compares `== true` and `== false` with the truth of the value. */
private fun isEqual(value: JsonElement?, expected: String): Boolean = when (expected) {
  "true" -> isTruthy(value)
  "false" -> !isTruthy(value)
  else -> value != null && text(value) == expected
}

private fun compares(operator: String, value: JsonElement?, expected: String): Boolean {
  val left = text(value).toDoubleOrNull() ?: return false
  val right = expected.toDoubleOrNull() ?: return false
  return when (operator) {
    "<" -> left < right
    "<=" -> left <= right
    ">" -> left > right
    else -> left >= right
  }
}

private fun isTruthy(value: JsonElement?): Boolean = when {
  value == null || value.isJsonNull -> false
  value !is JsonPrimitive -> true
  value.isBoolean -> value.asBoolean
  value.isNumber -> value.asDouble != 0.0
  else -> value.asString.isNotEmpty()
}

private fun text(value: JsonElement?): String = when (value) {
  is JsonPrimitive -> value.asString
  else -> ""
}
