package dev.cobalt.vscode.exthost

import com.google.gson.JsonParser
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

internal class FileLanguagesTest {
  @Test
  fun `a file gets the language that VS Code gives it`() {
    val languages = FileLanguages().apply { addBuiltIn() }
    val expected = mapOf(
      "README.md" to "markdown", "Main.KT" to "plaintext", "main.go" to "go", "Cargo.toml" to "plaintext", "app.d.ts" to "typescript",
      "Dockerfile" to "dockerfile", "makefile" to "makefile", "LICENSE" to "plaintext", ".gitignore" to "ignore", "" to "plaintext",
    )
    assertThat(expected.mapValues { (name, _) -> languages.languageOf(name) }).isEqualTo(expected)
  }

  @Test
  fun `an extension adds a language and cannot take a file type of VS Code`() {
    val languages = FileLanguages().apply { addBuiltIn() }
    languages.add(JsonParser.parseString("""[{"id":"kotlin","extensions":[".kt",".go"]},{"id":"empty"},{"extensions":[".x"]}]""").objects())
    assertThat(languages.languageOf("a.kt")).isEqualTo("kotlin")
    assertThat(languages.languageOf("a.go")).isEqualTo("go")
    assertThat(languages.languageOf("a.x")).isEqualTo("plaintext")
  }
}
