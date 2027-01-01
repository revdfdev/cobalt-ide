package dev.cobalt.workspace

import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.dsl.builder.bind
import com.intellij.ui.dsl.builder.panel

/** Settings | Appearance & Behavior | Cobalt Layout: switches between the Explorer and the Project view. */
internal class CobaltLayoutConfigurable : BoundConfigurable(CobaltWorkspaceBundle.message("layout.settings.title")) {
  private var selected: CobaltLayout = CobaltLayout.current()

  override fun createPanel(): DialogPanel = panel {
    buttonsGroup(CobaltWorkspaceBundle.message("layout.question")) {
      for (layout in CobaltLayout.entries) {
        row { radioButton(CobaltWorkspaceBundle.message(layout.textKey), layout) }
      }
    }.bind(::selected)
    row { comment(CobaltWorkspaceBundle.message("layout.settings.comment")) }
  }

  override fun reset() {
    selected = CobaltLayout.current()
    super.reset()
  }

  override fun apply() {
    super.apply()
    CobaltLayout.choose(selected)
  }
}
