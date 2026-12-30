package dev.cobalt.vscode.exthost

/** Translates a file pattern of VS Code. `*` stays in one folder, and `**` crosses folders. */
internal fun globToRegex(glob: String): Regex {
  val result = StringBuilder()
  var openGroups = 0
  var index = 0
  while (index < glob.length) {
    val character = glob[index]
    when {
      glob.startsWith("**/", index) -> {
        result.append("(?:.*/)?")
        index += 2
      }
      glob.startsWith("**", index) -> {
        result.append(".*")
        index++
      }
      character == '*' -> result.append("[^/]*")
      character == '?' -> result.append("[^/]")
      character == '{' -> {
        result.append("(?:")
        openGroups++
      }
      character == '}' && openGroups > 0 -> {
        result.append(')')
        openGroups--
      }
      character == ',' && openGroups > 0 -> result.append('|')
      character == '[' && glob.indexOf(']', index + 2) > 0 -> {
        val end = glob.indexOf(']', index + 2)
        val characters = glob.substring(index + 1, end)
        val isNegated = characters.startsWith('!') || characters.startsWith('^')
        val escaped = characters.drop(if (isNegated) 1 else 0).replace("\\", "\\\\").replace("[", "\\[").replace("&&", "&\\&")
        result.append(if (isNegated) "[^" else "[").append(escaped).append(']')
        index = end
      }
      else -> result.append(Regex.escape(character.toString()))
    }
    index++
  }
  repeat(openGroups) { result.append(')') }
  return Regex(result.toString())
}
