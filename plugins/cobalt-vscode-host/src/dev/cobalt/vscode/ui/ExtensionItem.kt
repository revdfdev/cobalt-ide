package dev.cobalt.vscode.ui

import dev.cobalt.vscode.openvsx.OpenVsxExtension
import dev.cobalt.vscode.store.InstalledVsCodeExtension

/** One row in a list of extensions. */
internal sealed interface ExtensionItem {
  val id: String
  val displayName: String
  val description: String
  val publisher: String

  data class Installed(val extension: InstalledVsCodeExtension) : ExtensionItem {
    override val id: String get() = extension.id
    override val displayName: String get() = extension.displayName
    override val description: String get() = extension.description
    override val publisher: String get() = extension.publisher
  }

  data class Available(val extension: OpenVsxExtension) : ExtensionItem {
    override val id: String get() = extension.id
    override val displayName: String get() = extension.displayName
    override val description: String get() = extension.description
    override val publisher: String get() = extension.namespace
  }
}
