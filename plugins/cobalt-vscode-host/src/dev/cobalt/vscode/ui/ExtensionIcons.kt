package dev.cobalt.vscode.ui

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.util.ui.ImageUtil
import com.intellij.util.ui.JBUI
import dev.cobalt.vscode.openvsx.OpenVsxClient
import java.awt.Image
import java.io.ByteArrayInputStream
import java.io.IOException
import java.nio.file.Files
import javax.imageio.ImageIO
import javax.swing.SwingUtilities

internal const val EXTENSION_ICON_SIZE = 42
private const val MAX_IMAGE_SIDE = 4096
private val LOG = logger<ExtensionIcons>()

/** Loads the icons of the extensions in the background. Use it only on the EDT. */
internal class ExtensionIcons(private val onLoaded: () -> Unit) {
  private val images = HashMap<String, Image?>()

  /** Returns null until the image is ready, and also when the extension has no usable image. */
  fun get(item: ExtensionItem): Image? {
    val (key, load) = when (item) {
      is ExtensionItem.Installed -> {
        val file = item.extension.iconPath ?: return null
        "$file@${item.extension.version}" to { if (Files.isRegularFile(file)) Files.readAllBytes(file) else null }
      }
      is ExtensionItem.Available -> {
        val url = item.extension.iconUrl ?: return null
        url to { OpenVsxClient.downloadIcon(url) }
      }
    }
    if (key !in images) {
      images[key] = null
      ApplicationManager.getApplication().executeOnPooledThread { loadImage(key, load) }
    }
    return images[key]
  }

  private fun loadImage(key: String, load: () -> ByteArray?) {
    val image = try {
      load()?.let(::decode)
    }
    catch (e: IOException) {
      LOG.debug("Cannot load the icon $key", e)
      null
    }
    if (image == null) return
    SwingUtilities.invokeLater {
      images[key] = image
      onLoaded()
    }
  }

  /** Reads the size first, because a small file can hold a huge image. */
  private fun decode(bytes: ByteArray): Image? {
    ImageIO.createImageInputStream(ByteArrayInputStream(bytes)).use { stream ->
      val reader = ImageIO.getImageReaders(stream).asSequence().firstOrNull() ?: return null
      try {
        reader.input = stream
        if (reader.getWidth(0) > MAX_IMAGE_SIDE || reader.getHeight(0) > MAX_IMAGE_SIDE) return null
        // Twice the size keeps the icon sharp on a HiDPI screen.
        val side = JBUI.scale(EXTENSION_ICON_SIZE) * 2
        return ImageUtil.scaleImage(reader.read(0), side, side)
      }
      finally {
        reader.dispose()
      }
    }
  }
}
