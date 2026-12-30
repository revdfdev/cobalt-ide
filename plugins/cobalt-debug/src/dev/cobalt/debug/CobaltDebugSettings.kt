package dev.cobalt.debug

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.RoamingType
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service

/**
 * The paths of the debug tools. An empty path means that Cobalt finds the tool on the PATH.
 *
 * The paths belong to one machine, so they do not roam.
 */
@Service(Service.Level.APP)
@State(name = "CobaltDebugSettings", storages = [Storage(value = "cobaltDebug.xml", roamingType = RoamingType.DISABLED)])
class CobaltDebugSettings : SimplePersistentStateComponent<CobaltDebugSettings.Paths>(Paths()) {
  class Paths : BaseState() {
    var delvePath: String? by string()
    var lldbDapPath: String? by string()
    var gdbPath: String? by string()
    var nodePath: String? by string()
    var jsDebugServerPath: String? by string()
  }

  companion object {
    fun getInstance(): CobaltDebugSettings = service()
  }
}
