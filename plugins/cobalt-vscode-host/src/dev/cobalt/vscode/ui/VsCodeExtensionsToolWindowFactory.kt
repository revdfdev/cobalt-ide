package dev.cobalt.vscode.ui

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileChooser.FileChooser
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.ui.JBSplitter
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.components.JBPanel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.ui.content.ContentFactory
import com.intellij.util.ui.JBUI
import dev.cobalt.vscode.CobaltVsCodeBundle
import dev.cobalt.vscode.host.VsCodeHostService
import dev.cobalt.vscode.openvsx.OpenVsxClient
import dev.cobalt.vscode.openvsx.OpenVsxExtension
import dev.cobalt.vscode.store.InstalledVsCodeExtension
import dev.cobalt.vscode.store.VsCodeExtensionStore
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.nio.file.Files
import java.nio.file.Path
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.SwingUtilities

class VsCodeExtensionsToolWindowFactory : ToolWindowFactory, DumbAware {
  override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
    val panel = VsCodeExtensionsPanel(project)
    val content = ContentFactory.getInstance().createContent(panel, "", false)
    Disposer.register(content, panel)
    toolWindow.contentManager.addContent(content)
  }
}

private const val MAX_LOG_CHARS = 100_000

private class VsCodeExtensionsPanel(private val project: Project) : JBPanel<VsCodeExtensionsPanel>(BorderLayout()), Disposable {
  private val searchField = JBTextField("", 20)
  private val searchModel = DefaultListModel<OpenVsxExtension>()
  private val searchList = JBList(searchModel)
  private val installedModel = DefaultListModel<InstalledVsCodeExtension>()
  private val installedList = JBList(installedModel)
  private val logArea = JBTextArea(6, 30).apply { isEditable = false; lineWrap = true }
  private val statusLabel = JBLabel(CobaltVsCodeBundle.message("vscode.status.idle"))
  private val service = VsCodeHostService.getInstance(project)

  init {
    border = JBUI.Borders.empty(6)
    service.logListener = ::appendLog

    val searchTop = JBPanel<JBPanel<*>>(BorderLayout(4, 0)).apply {
      add(searchField, BorderLayout.CENTER)
      add(JButton(CobaltVsCodeBundle.message("vscode.search.button")).apply { addActionListener { runSearch() } }, BorderLayout.EAST)
    }
    searchField.addActionListener { runSearch() }

    val searchButtons = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 4, 2)).apply {
      add(JButton(CobaltVsCodeBundle.message("vscode.install.openvsx")).apply { addActionListener { installSelectedFromOpenVsx() } })
      add(JButton(CobaltVsCodeBundle.message("vscode.install.vsix")).apply { addActionListener { installLocalVsix() } })
    }

    val installedButtons = JBPanel<JBPanel<*>>(FlowLayout(FlowLayout.LEFT, 4, 2)).apply {
      add(JButton(CobaltVsCodeBundle.message("vscode.start.host")).apply { addActionListener { startSelected() } })
      add(JButton(CobaltVsCodeBundle.message("vscode.stop.host")).apply { addActionListener { service.stop() } })
      add(JButton(CobaltVsCodeBundle.message("vscode.uninstall")).apply { addActionListener { uninstallSelected() } })
    }

    val extPanel = JBSplitter(true, 0.5f).apply {
      firstComponent = JBPanel<JBPanel<*>>(BorderLayout(0, 4)).apply {
        add(searchTop, BorderLayout.NORTH)
        add(JBScrollPane(searchList), BorderLayout.CENTER)
        add(searchButtons, BorderLayout.SOUTH)
      }
      secondComponent = JBPanel<JBPanel<*>>(BorderLayout(0, 4)).apply {
        add(installedButtons, BorderLayout.NORTH)
        add(JBScrollPane(installedList), BorderLayout.CENTER)
      }
    }

    val split = JBSplitter(true, 0.72f).apply {
      firstComponent = extPanel
      secondComponent = JBPanel<JBPanel<*>>(BorderLayout(0, 2)).apply {
        add(JBScrollPane(logArea), BorderLayout.CENTER)
        add(statusLabel, BorderLayout.SOUTH)
      }
    }
    add(split, BorderLayout.CENTER)

    refreshInstalled()
  }

  private fun refreshInstalled() {
    ApplicationManager.getApplication().executeOnPooledThread {
      val list = VsCodeExtensionStore.listInstalled()
      SwingUtilities.invokeLater {
        installedModel.clear()
        list.forEach(installedModel::addElement)
      }
    }
  }

  private fun runSearch() {
    val q = searchField.text.trim()
    if (q.isEmpty()) return
    statusLabel.text = CobaltVsCodeBundle.message("vscode.status.searching")
    ApplicationManager.getApplication().executeOnPooledThread {
      try {
        val found = OpenVsxClient.search(q)
        SwingUtilities.invokeLater {
          searchModel.clear()
          found.forEach(searchModel::addElement)
          statusLabel.text = "${found.size} result(s) from Open VSX"
        }
      } catch (ex: Exception) {
        SwingUtilities.invokeLater {
          statusLabel.text = CobaltVsCodeBundle.message("vscode.status.error", ex.message ?: ex.javaClass.simpleName)
        }
      }
    }
  }

  private fun installSelectedFromOpenVsx() {
    val selected = searchList.selectedValue ?: return
    statusLabel.text = CobaltVsCodeBundle.message("vscode.status.downloading", selected.displayName)
    ApplicationManager.getApplication().executeOnPooledThread {
      var tmp: Path? = null
      try {
        tmp = OpenVsxClient.downloadVsix(selected)
        val installed = VsCodeExtensionStore.installVsix(tmp)
        SwingUtilities.invokeLater {
          statusLabel.text = CobaltVsCodeBundle.message("vscode.status.installed", installed.displayName, installed.id)
          refreshInstalled()
        }
      } catch (ex: Exception) {
        SwingUtilities.invokeLater {
          statusLabel.text = CobaltVsCodeBundle.message("vscode.status.error", ex.message ?: ex.javaClass.simpleName)
        }
      } finally {
        tmp?.let { runCatching { Files.deleteIfExists(it) } }
      }
    }
  }

  private fun installLocalVsix() {
    val descriptor = FileChooserDescriptorFactory.createSingleFileDescriptor("vsix").apply {
      title = CobaltVsCodeBundle.message("vscode.chooser.vsix.title")
    }
    val chosen = FileChooser.chooseFile(descriptor, project, null) ?: return
    ApplicationManager.getApplication().executeOnPooledThread {
      try {
        val installed = VsCodeExtensionStore.installVsix(Path.of(chosen.path))
        SwingUtilities.invokeLater {
          statusLabel.text = CobaltVsCodeBundle.message("vscode.status.installed", installed.displayName, installed.id)
          refreshInstalled()
        }
      } catch (ex: Exception) {
        SwingUtilities.invokeLater {
          statusLabel.text = CobaltVsCodeBundle.message("vscode.status.error", ex.message ?: ex.javaClass.simpleName)
        }
      }
    }
  }

  private fun startSelected() {
    val ext = installedList.selectedValue ?: return
    ApplicationManager.getApplication().executeOnPooledThread {
      try {
        service.start(ext)
      } catch (ex: Exception) {
        SwingUtilities.invokeLater {
          statusLabel.text = CobaltVsCodeBundle.message("vscode.status.error", ex.message ?: ex.javaClass.simpleName)
        }
      }
    }
  }

  private fun uninstallSelected() {
    val ext = installedList.selectedValue ?: return
    ApplicationManager.getApplication().executeOnPooledThread {
      VsCodeExtensionStore.uninstall(ext)
      SwingUtilities.invokeLater {
        statusLabel.text = CobaltVsCodeBundle.message("vscode.status.uninstalled", ext.displayName)
        refreshInstalled()
      }
    }
  }

  private fun appendLog(line: String) {
    logArea.append("$line\n")
    val extraChars = logArea.document.length - MAX_LOG_CHARS
    if (extraChars > 0) logArea.document.remove(0, extraChars)
    logArea.caretPosition = logArea.document.length
  }

  override fun dispose() {
    service.logListener = null
  }
}
