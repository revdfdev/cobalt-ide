package dev.cobalt.vscode.exthost

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.util.concurrent.ConcurrentHashMap

private const val NAVIGATION = "navigation"

/** A view that shows a page. [containerTitle] is the name of the group of views to which it belongs. */
internal data class ContributedView(val id: String, val name: String, val containerId: String, val containerTitle: String, private val conditions: List<WhenClause>) {
  fun isAvailable(context: (String) -> JsonElement?): Boolean = conditions.all { it.matches(context) }
}

/** An entry of a menu: a command, or a menu of its own when [submenuId] is set. */
internal data class MenuEntry(val commandId: String?, val submenuId: String?, val group: String, val order: Double, private val condition: WhenClause) {
  /** VS Code shows this group as buttons and the other groups in the menu of the three dots. */
  val isButton: Boolean get() = group == NAVIGATION

  fun isAvailable(context: (String) -> JsonElement?): Boolean = condition.matches(context)
}

internal data class Submenu(val title: String, val icon: String?)

/**
 * The views of the secondary side bar. An extension that names this side bar shows only the views for it there.
 * An extension that knows only the primary side bar shows its views in the secondary one, because Cobalt has one side bar for both.
 */
internal fun sideBarViews(contributions: JsonObject): List<ContributedView> {
  val containers = contributions.objectAt("viewsContainers") ?: return emptyList()
  val shown = containers.objects("secondarySidebar").ifEmpty { containers.objects("activitybar") }
  return shown.flatMap { container ->
    val containerId = container.string("id") ?: return@flatMap emptyList()
    contributions.objectAt("views")?.objects(containerId).orEmpty().filter { it.string("type") == "webview" }.mapNotNull { view ->
      val id = view.string("id") ?: return@mapNotNull null
      val name = view.string("name") ?: id
      ContributedView(id, name, containerId, container.string("title") ?: name, listOf(container, view).map { WhenClause.parse(it.string("when")) })
    }
  }
}

/** The entries of a menu in the order of VS Code: the buttons first, then the groups by name. */
internal fun menuEntries(contributions: JsonObject, menuId: String): List<MenuEntry> =
  contributions.objectAt("menus")?.objects(menuId).orEmpty().map { entry ->
    val groupText = entry.string("group").orEmpty()
    val order = groupText.substringAfterLast('@', "").toDoubleOrNull() ?: 0.0
    MenuEntry(entry.string("command"), entry.string("submenu"), groupText.substringBeforeLast('@'), order, WhenClause.parse(entry.string("when")))
  }.sortedWith(compareBy({ !it.isButton }, { it.group }, { it.order }))

/** The values that the `when` clauses of an extension read. */
internal class ContextKeys(private val setting: (String) -> JsonElement?, private val onChange: () -> Unit) {
  private val values = ConcurrentHashMap<String, JsonElement>()

  fun set(key: String, value: JsonElement) {
    val oldValue = if (value.isJsonNull) values.remove(key) else values.put(key, value)
    if (oldValue != value) onChange()
  }

  fun get(key: String): JsonElement? = values[key] ?: if (key.startsWith("config.")) setting(key.removePrefix("config.")) else null
}
