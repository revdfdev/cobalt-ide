package dev.cobalt.vscode.exthost

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

internal class HostUriTest {
  @Test
  fun `an address stays the same after reading and writing`() {
    for (address in listOf("https://example.com/a/b?x=1&y=2#top", "https://example.com/a%20b", "mailto:somebody@example.com", "file:///home/a%20b/%C3%A9.txt")) {
      assertThat(uriText(parseUri(address)!!)).isEqualTo(address)
    }
  }

  @Test
  fun `reads the parts of a command link`() {
    val uri = parseUri("command:sample.run?%5B%22a%2Bb%22%2C1%5D")!!
    assertThat(uri.string("scheme")).isEqualTo("command")
    assertThat(uri.string("path")).isEqualTo("sample.run")
    assertThat(uri.string("query")).isEqualTo("""["a+b",1]""")
  }

  @Test
  fun `keeps a percent sign that starts no code`() {
    assertThat(parseUri("https://example.com/100%")!!.string("path")).isEqualTo("/100%")
    assertThat(parseUri("no address")).isNull()
  }

  @Test
  fun `file patterns follow VS Code`() {
    fun matches(glob: String, path: String) = globToRegex(glob).matches(path)
    assertThat(matches("**/*.{ts,js}", "a.ts")).isTrue()
    assertThat(matches("**/*.{ts,js}", "src/deep/a.js")).isTrue()
    assertThat(matches("*.ts", "src/a.ts")).isFalse()
    assertThat(matches("src/**", "src/deep/a.ts")).isTrue()
    assertThat(matches("**/node_modules/**", "node_modules/x/a.js")).isTrue()
    assertThat(matches("[!a]?.txt", "bc.txt")).isTrue()
    assertThat(matches("[!a]?.txt", "ac.txt")).isFalse()
    assertThat(matches("a.ts", "abts")).isFalse()
    assertThat(matches("{a", "a")).isTrue()
  }
}
