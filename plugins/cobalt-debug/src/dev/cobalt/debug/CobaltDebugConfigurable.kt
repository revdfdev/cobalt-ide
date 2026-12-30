package dev.cobalt.debug

import com.intellij.openapi.options.BoundConfigurable
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import kotlin.reflect.KMutableProperty1

/** The page Settings | Tools | Cobalt Debuggers. */
internal class CobaltDebugConfigurable : BoundConfigurable(CobaltDebugBundle.message("settings.title")) {
  override fun createPanel(): DialogPanel {
    val paths = CobaltDebugSettings.getInstance().state
    return panel {
      pathRow(paths, CobaltDebugBundle.message("settings.delve"), CobaltDebugSettings.Paths::delvePath)
      pathRow(paths, CobaltDebugBundle.message("settings.lldb"), CobaltDebugSettings.Paths::lldbDapPath)
      pathRow(paths, CobaltDebugBundle.message("settings.gdb"), CobaltDebugSettings.Paths::gdbPath)
      pathRow(paths, CobaltDebugBundle.message("settings.node"), CobaltDebugSettings.Paths::nodePath)
      row(CobaltDebugBundle.message("settings.jsDebug")) {
        textFieldWithBrowseButton()
          .bindText({ paths.jsDebugServerPath.orEmpty() }, { paths.jsDebugServerPath = it.trim().ifEmpty { null } })
          .align(AlignX.FILL)
          .comment(CobaltDebugBundle.message("settings.jsDebug.comment", DebugToolLocator.defaultJsDebugServer.toString()))
      }
      row {
        comment(CobaltDebugBundle.message("settings.comment"))
      }
    }
  }

  private fun com.intellij.ui.dsl.builder.Panel.pathRow(
    paths: CobaltDebugSettings.Paths,
    label: String,
    property: KMutableProperty1<CobaltDebugSettings.Paths, String?>,
  ) {
    row(label) {
      textFieldWithBrowseButton()
        .bindText({ property.get(paths).orEmpty() }, { property.set(paths, it.trim().ifEmpty { null }) })
        .align(AlignX.FILL)
    }
  }
}
