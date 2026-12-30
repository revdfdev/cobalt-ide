package dev.cobalt.vscode.exthost

import com.google.gson.JsonObject
import java.io.ByteArrayOutputStream

private const val KEPT_CHARACTERS = ";,/?:@&=+$-_.!~*'()#[]"
private val URI_TEXT = Regex("""^([a-zA-Z][\w+.-]*):(?://([^/?#]*))?([^?#]*)(?:\?([^#]*))?(?:#(.*))?$""")

/** Writes the parts of a URI as VS Code does before it opens an address. The parts hold decoded text. */
internal fun uriText(uri: JsonObject): String = buildString {
  uri.string("scheme")?.takeIf { it.isNotEmpty() }?.let { append(it).append(':') }
  val authority = uri.string("authority").orEmpty()
  if (authority.isNotEmpty() || uri.string("scheme") == "file") append("//").append(authority)
  append(encode(uri.string("path").orEmpty()))
  uri.string("query")?.takeIf { it.isNotEmpty() }?.let { append('?').append(encode(it)) }
  uri.string("fragment")?.takeIf { it.isNotEmpty() }?.let { append('#').append(encode(it)) }
}

/** Returns `null` for a text that is not a URI. */
internal fun parseUri(text: String): JsonObject? {
  val (scheme, authority, path, query, fragment) = URI_TEXT.find(text)?.destructured ?: return null
  return JsonObject().apply {
    addProperty("\$mid", 1)
    addProperty("scheme", scheme)
    addProperty("authority", authority)
    addProperty("path", decode(path))
    addProperty("query", decode(query))
    addProperty("fragment", decode(fragment))
  }
}

private fun encode(text: String): String = buildString {
  for (byte in text.toByteArray()) {
    val character = byte.toInt().toChar()
    if (byte > 0 && (character.isLetterOrDigit() || character in KEPT_CHARACTERS)) append(character)
    else append('%').append("%02X".format(byte.toInt() and 0xFF))
  }
}

/** Unlike `URLDecoder`, this keeps a plus sign and a percent sign that starts no code. */
private fun decode(text: String): String {
  val bytes = ByteArrayOutputStream()
  var index = 0
  while (index < text.length) {
    val code = if (text[index] == '%') text.drop(index + 1).take(2).takeIf { it.length == 2 }?.toIntOrNull(16) else null
    if (code != null) {
      bytes.write(code)
      index += 3
    }
    else {
      val end = if (text[index].isHighSurrogate() && index + 1 < text.length) index + 2 else index + 1
      bytes.writeBytes(text.substring(index, end).toByteArray())
      index = end
    }
  }
  return bytes.toString(Charsets.UTF_8)
}
