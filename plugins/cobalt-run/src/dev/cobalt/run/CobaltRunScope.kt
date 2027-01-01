package dev.cobalt.run

import com.intellij.openapi.components.Service
import kotlinx.coroutines.CoroutineScope

/** The platform cancels [scope] when the project closes or the plugin unloads. */
@Service(Service.Level.PROJECT)
internal class CobaltRunScope(val scope: CoroutineScope)
