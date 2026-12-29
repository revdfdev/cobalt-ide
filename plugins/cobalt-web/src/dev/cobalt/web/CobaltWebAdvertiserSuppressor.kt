package dev.cobalt.web

import com.intellij.openapi.project.Project
import com.intellij.openapi.updateSettings.impl.pluginsAdvertisement.PluginAdvertiserSuppressor
import com.intellij.openapi.vfs.VirtualFile
import dev.cobalt.web.lsp.isWebFile

class CobaltWebAdvertiserSuppressor : PluginAdvertiserSuppressor {
  override fun isSuppressedFor(project: Project, file: VirtualFile): Boolean = isWebFile(file)
}
