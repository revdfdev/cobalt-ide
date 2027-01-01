package dev.cobalt.workspace

import com.intellij.icons.AllIcons
import com.intellij.ide.SelectInContext
import com.intellij.ide.SelectInTarget
import com.intellij.ide.StandardTargetWeights
import com.intellij.ide.impl.ProjectViewSelectInTarget
import com.intellij.ide.projectView.ProjectView
import com.intellij.ide.projectView.ViewSettings
import com.intellij.ide.projectView.impl.ProjectAbstractTreeStructureBase
import com.intellij.ide.projectView.impl.ProjectTreeStructure
import com.intellij.ide.projectView.impl.ProjectViewPane
import com.intellij.ide.projectView.impl.ProjectViewTree
import com.intellij.ide.projectView.impl.nodes.ProjectViewProjectNode
import com.intellij.ide.projectView.impl.nodes.PsiDirectoryNode
import com.intellij.ide.util.treeView.AbstractTreeNode
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootEvent
import com.intellij.openapi.roots.ModuleRootListener
import com.intellij.psi.PsiManager
import com.intellij.ui.SimpleTextAttributes
import com.intellij.util.concurrency.annotations.RequiresEdt
import javax.swing.Icon
import javax.swing.tree.DefaultTreeModel

/** The action ids of the Explorer title bar, as in VS Code: new file, new folder, add a folder, refresh. */
private val TOOLBAR_ACTION_IDS = listOf("NewFile", "NewDir", "Cobalt.AddFolderToWorkspace", "Synchronize")

/**
 * The VS Code explorer in the Project view: each workspace folder is a root, with no modules, libraries or scratches.
 * It shows the same folders as the Project view, because both read the content roots of the project.
 */
internal class CobaltExplorerPane(project: Project) : ProjectViewPane(project) {
  companion object {
    const val ID: String = "CobaltExplorer"
  }

  override fun getId(): String = ID

  override fun getTitle(): String = CobaltWorkspaceBundle.message("explorer.title")

  override fun getIcon(): Icon = AllIcons.Nodes.Folder

  override fun getWeight(): Int = 1

  override fun isDefaultPane(project: Project): Boolean = CobaltLayout.current() == CobaltLayout.EXPLORER

  override fun createSelectInTarget(): SelectInTarget = ExplorerSelectInTarget(myProject)

  override fun createStructure(): ProjectAbstractTreeStructureBase = ExplorerTreeStructure(myProject)

  override fun createTree(treeModel: DefaultTreeModel): ProjectViewTree {
    val tree = super.createTree(treeModel)
    updateEmptyText(tree)
    myProject.messageBus.connect(this).subscribe(ModuleRootListener.TOPIC, object : ModuleRootListener {
      override fun rootsChanged(event: ModuleRootEvent) {
        ApplicationManager.getApplication().invokeLater({ updateEmptyText(tree) }, ModalityState.any(), myProject.disposed)
      }
    })
    return tree
  }

  /** The tree is also empty for a moment while it loads. So the text shows only when the workspace has no folder. */
  @RequiresEdt
  private fun updateEmptyText(tree: ProjectViewTree) {
    val emptyText = tree.emptyText
    emptyText.clear()
    if (myProject.isDisposed || CobaltWorkspaceManager.topLevelFolders(myProject).isNotEmpty()) return
    emptyText.appendLine(CobaltWorkspaceBundle.message("explorer.empty"))
    emptyText.appendLine(CobaltWorkspaceBundle.message("explorer.empty.add"), SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES) {
      chooseAndAddFolder(myProject)
    }
  }

  override fun supportsFlattenModules(): Boolean = false

  override fun supportsShowScratchesAndConsoles(): Boolean = false

  override fun addToolbarActions(actionGroup: DefaultActionGroup) {
    val actionManager = ActionManager.getInstance()
    for (id in TOOLBAR_ACTION_IDS) {
      actionManager.getAction(id)?.let(actionGroup::add)
    }
  }
}

private class ExplorerTreeStructure(project: Project) : ProjectTreeStructure(project, CobaltExplorerPane.ID) {
  override fun createRoot(project: Project, settings: ViewSettings): AbstractTreeNode<*> = ExplorerRootNode(project, settings)

  override fun isShowLibraryContents(): Boolean = false

  override fun isShowScratchesAndConsoles(): Boolean = false

  override fun isShowExcludedFiles(): Boolean = ProjectView.getInstance(myProject).isShowExcludedFiles(CobaltExplorerPane.ID)

  override fun isUseFileNestingRules(): Boolean = ProjectView.getInstance(myProject).isUseFileNestingRules(CobaltExplorerPane.ID)
}

/** Shows each workspace folder as a root. A content root inside another root stays inside it. */
private class ExplorerRootNode(project: Project, settings: ViewSettings) : ProjectViewProjectNode(project, settings) {
  override fun getChildren(): Collection<AbstractTreeNode<*>> {
    val currentProject = project ?: return emptyList()
    if (currentProject.isDisposed || currentProject.isDefault) return emptyList()
    val psiManager = PsiManager.getInstance(currentProject)
    return CobaltWorkspaceManager.topLevelFolders(currentProject)
      .mapNotNull { root -> psiManager.findDirectory(root)?.let { PsiDirectoryNode(currentProject, it, settings) } }
  }
}

private class ExplorerSelectInTarget(project: Project) : ProjectViewSelectInTarget(project), DumbAware {
  override fun toString(): String = CobaltWorkspaceBundle.message("explorer.title")

  override fun isSubIdSelectable(subId: String, context: SelectInContext): Boolean = canSelect(context)

  override fun getMinorViewId(): String = CobaltExplorerPane.ID

  override fun getWeight(): Float = StandardTargetWeights.PROJECT_WEIGHT + 0.5f
}
