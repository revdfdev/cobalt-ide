package dev.cobalt.vscode.exthost

import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

internal class ViewContributionsTest {
  private fun json(text: String): JsonObject = JsonParser.parseString(text).asJsonObject

  @Test
  fun `an extension for the secondary side bar shows only its views for it`() {
    val views = sideBarViews(json("""{
      "viewsContainers": {
        "activitybar": [{"id": "old", "title": "Old", "when": "isOld"}, {"id": "sessions", "title": "Sessions"}],
        "secondarySidebar": [{"id": "new", "title": "Claude Code", "when": "!isOld"}]},
      "views": {"old": [{"type": "webview", "id": "oldView"}], "sessions": [{"type": "webview", "id": "list"}], "new": [{"type": "webview", "id": "newView", "name": "Chat"}]}}"""))

    assertThat(views.map { it.id }).containsExactly("newView")
    assertThat(views.single().containerTitle).isEqualTo("Claude Code")
    assertThat(views.single().isAvailable { null }).isTrue()
    assertThat(views.single().isAvailable { JsonPrimitive(true) }).isFalse()
  }

  @Test
  fun `an extension for the primary side bar shows its pages and no trees`() {
    val views = sideBarViews(json("""{
      "viewsContainers": {"activitybar": [{"id": "bar", "title": "Antigravity"}]},
      "views": {"bar": [{"type": "webview", "id": "panel", "name": "Panel"}, {"id": "tree", "name": "Tree"}]}}"""))

    assertThat(views.map { it.id }).containsExactly("panel")
    assertThat(sideBarViews(json("{}"))).isEmpty()
  }

  @Test
  fun `menus have the buttons first and keep the order of the groups`() {
    val entries = menuEntries(json("""{"menus": {"view/title": [
      {"command": "c", "group": "2_help@1"}, {"submenu": "more", "group": "navigation@9"}, {"command": "b", "group": "1_settings@2"},
      {"command": "a", "group": "1_settings@1"}, {"command": "new", "group": "navigation@1", "when": "view == panel"}, {"command": "none"}]}}"""), "view/title")

    assertThat(entries.map { it.commandId ?: it.submenuId }).containsExactly("new", "more", "none", "a", "b", "c")
    assertThat(entries.map { it.isButton }).containsExactly(true, true, false, false, false, false)
    assertThat(entries.first().isAvailable { JsonPrimitive("other") }).isFalse()
  }

  @Test
  fun `context keys tell about real changes only`() {
    var changes = 0
    val keys = ContextKeys({ name -> JsonPrimitive("value of $name") }) { changes++ }
    keys.set("a", JsonPrimitive(1))
    keys.set("a", JsonPrimitive(1))
    keys.set("a", JsonNull.INSTANCE)

    assertThat(changes).isEqualTo(2)
    assertThat(keys.get("a")).isNull()
    assertThat(keys.get("config.claudeCode.useTerminal")).isEqualTo(JsonPrimitive("value of claudeCode.useTerminal"))
  }
}
