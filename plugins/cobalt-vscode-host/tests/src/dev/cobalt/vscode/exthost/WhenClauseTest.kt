package dev.cobalt.vscode.exthost

import com.google.gson.JsonParser
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

internal class WhenClauseTest {
  private val context = JsonParser.parseString(
    """{"yes":true,"no":false,"empty":"","count":3,"view":"claudeVSCodeSidebarSecondary","claude-vscode.newLook":true,"claude-vscode.sideBarHistory":"closed",
      "resource":"file:///a","tabs":["file:///a"],"scmProviderRootUri":"file:///repo"}""").asJsonObject

  private fun matches(clause: String?) = WhenClause.parse(clause).matches(context::get)

  @Test
  fun `the clauses of Claude Code and Antigravity`() {
    assertThat(matches("view =~ /^claudeVSCodeSidebar/ && claude-vscode.newLook && claude-vscode.sideBarHistory == closed")).isTrue()
    assertThat(matches("view =~ /^claudeVSCodeSidebar/ && claude-vscode.newLook && claude-vscode.sideBarHistory == open")).isFalse()
    assertThat(matches("!claude-code:doesNotSupportSecondarySidebar")).isTrue()
    assertThat(matches("claude-code:doesNotSupportSecondarySidebar")).isFalse()
    assertThat(matches("!yes && scmProviderRootUri =~ /^(file|vscode-remote):/")).isFalse()
    assertThat(matches("scmProviderRootUri =~ /^(file|vscode-remote):/")).isTrue()
    assertThat(matches("view == antigravity.panel && !antigravity.isEnterprise")).isFalse()
  }

  @Test
  fun `operators follow VS Code`() {
    assertThat(matches("no || yes && yes")).isTrue()
    assertThat(matches("(no || yes) && no")).isFalse()
    assertThat(matches("empty")).isFalse()
    assertThat(matches("view == 'claudeVSCodeSidebarSecondary'")).isTrue()
    assertThat(matches("missing != something")).isTrue()
    assertThat(matches("missing == false")).isTrue()
    assertThat(matches("resource in tabs")).isTrue()
    assertThat(matches("view not in tabs")).isTrue()
    assertThat(matches("count >= 3 && count < 4")).isTrue()
    assertThat(matches("false")).isFalse()
  }

  @Test
  fun `no clause and a clause with a syntax error always match`() {
    for (clause in listOf(null, "", "no &&", "(no", "no =~ /[/", "no no")) assertThat(matches(clause)).describedAs("%s", clause).isTrue()
  }
}
