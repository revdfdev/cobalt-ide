package dev.cobalt.web.psi

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.psi.PsiElement
import dev.cobalt.web.parser.WebElementTypes

class WebImportDecl(node: ASTNode) : ASTWrapperPsiElement(node)
class WebExportDecl(node: ASTNode) : ASTWrapperPsiElement(node)
class WebFunctionDecl(node: ASTNode) : ASTWrapperPsiElement(node)
class WebClassDecl(node: ASTNode) : ASTWrapperPsiElement(node)
class WebInterfaceDecl(node: ASTNode) : ASTWrapperPsiElement(node)
class WebTypeDecl(node: ASTNode) : ASTWrapperPsiElement(node)
class WebEnumDecl(node: ASTNode) : ASTWrapperPsiElement(node)
class WebVarDecl(node: ASTNode) : ASTWrapperPsiElement(node)
class WebBlock(node: ASTNode) : ASTWrapperPsiElement(node)

object WebPsiFactory {
  fun createElement(node: ASTNode): PsiElement = when (node.elementType) {
    WebElementTypes.IMPORT_DECL -> WebImportDecl(node)
    WebElementTypes.EXPORT_DECL -> WebExportDecl(node)
    WebElementTypes.FUNCTION_DECL -> WebFunctionDecl(node)
    WebElementTypes.CLASS_DECL -> WebClassDecl(node)
    WebElementTypes.INTERFACE_DECL -> WebInterfaceDecl(node)
    WebElementTypes.TYPE_DECL -> WebTypeDecl(node)
    WebElementTypes.ENUM_DECL -> WebEnumDecl(node)
    WebElementTypes.VAR_DECL -> WebVarDecl(node)
    WebElementTypes.BLOCK -> WebBlock(node)
    else -> ASTWrapperPsiElement(node)
  }
}
