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
import com.intellij.ui.components.JBTabbedPane
import com.intellij.ui.components.JBTextArea
import com.intellij.ui.components.JBTextField
import com.intellij.ui.content.ContentFactory
import com.intellij.ui.jcef.JBCefApp
import com.intellij.ui.jcef.JBCefBrowser
import com.intellij.ui.jcef.JBCefJSQuery
import com.intellij.util.ui.JBUI
import dev.cobalt.vscode.CobaltVsCodeBundle
import dev.cobalt.vscode.host.VsCodeHostRunner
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

class VsCodeHostToolWindowFactory : ToolWindowFactory, DumbAware {
  override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
    val panel = VsCodeHostPanel(project)
    val content = ContentFactory.getInstance().createContent(panel, "", false)
    Disposer.register(content, panel)
    toolWindow.contentManager.addContent(content)
  }
}

private class VsCodeHostPanel(private val project: Project) : JBPanel<VsCodeHostPanel>(BorderLayout()), Disposable {
  private val searchField = JBTextField("", 20)
  private val searchModel = DefaultListModel<OpenVsxExtension>()
  private val searchList = JBList(searchModel)
  private val installedModel = DefaultListModel<InstalledVsCodeExtension>()
  private val installedList = JBList(installedModel)
  private val logArea = JBTextArea(6, 30).apply { isEditable = false; lineWrap = true }
  private val statusLabel = JBLabel(CobaltVsCodeBundle.message("vscode.status.idle"))
  private val tabs = JBTabbedPane()
  private val webviewTabs = JBTabbedPane()
  private val browsers = LinkedHashMap<String, JBCefBrowser>()

  private val runner = VsCodeHostRunner(
    project = project,
    onLog = { line ->
      SwingUtilities.invokeLater {
        logArea.append("$line\n")
        if (logArea.document.length > 100_000) {
          runCatching { logArea.document.remove(0, logArea.document.length - 100_000) }
        }
        logArea.caretPosition = logArea.document.length
      }
    },
    onWebviewHtml = { viewId, html -> SwingUtilities.invokeLater { mountWebview(viewId, html) } },
    onWebviewPostMessage = { viewId, msgJson ->
      SwingUtilities.invokeLater {
        browsers[viewId]?.cefBrowser?.executeJavaScript(
          "window.dispatchEvent(new MessageEvent('message', { data: $msgJson }));",
          "",
          0,
        )
      }
    },
  )

  init {
    border = JBUI.Borders.empty(6)
    Disposer.register(this, runner)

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
      add(JButton(CobaltVsCodeBundle.message("vscode.stop.host")).apply { addActionListener { runner.stop() } })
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

    tabs.addTab(CobaltVsCodeBundle.message("vscode.tab.extensions"), extPanel)
    tabs.addTab(CobaltVsCodeBundle.message("vscode.tab.views"), webviewTabs)

    val split = JBSplitter(true, 0.72f).apply {
      firstComponent = tabs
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
        runner.start(ext)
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

  private fun mountWebview(viewId: String, rawHtml: String) {
    if (!JBCefApp.isSupported()) {
      statusLabel.text = CobaltVsCodeBundle.message("vscode.jcef.unavailable")
      return
    }
    val browser = browsers.getOrPut(viewId) {
      val b = JBCefBrowser()
      val query = JBCefJSQuery.create(b as com.intellij.ui.jcef.JBCefBrowserBase)
      query.addHandler { payload ->
        runner.sendWebviewMessage(viewId, payload)
        null
      }
      Disposer.register(this, b)
      webviewTabs.addTab(viewId, b.component)
      tabs.selectedComponent = webviewTabs
      b.jbCefClient.addLoadHandler(object : org.cef.handler.CefLoadHandlerAdapter() {
        override fun onLoadEnd(
          cefBrowser: org.cef.browser.CefBrowser?,
          frame: org.cef.browser.CefFrame?,
          httpStatusCode: Int,
        ) {
          val bridge = """
            window.acquireVsCodeApi = function() {
              return {
                postMessage: function(msg) { ${query.inject("JSON.stringify(msg)")} },
                getState: function() { return undefined; },
                setState: function(s) { return s; }
              };
            };
          """.trimIndent()
          cefBrowser?.executeJavaScript(bridge, "", 0)
        }
      }, b.cefBrowser)
      b
    }
    browser.loadHTML(rawHtml)
    webviewTabs.selectedComponent = browser.component
    tabs.selectedComponent = webviewTabs
  }

  override fun dispose() {
    browsers.clear()
  }
}
