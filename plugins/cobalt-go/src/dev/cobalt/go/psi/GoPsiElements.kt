package dev.cobalt.go.psi

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.psi.PsiElement
import dev.cobalt.go.parser.GoElementTypes

class GoPackageClause(node: ASTNode) : ASTWrapperPsiElement(node)
class GoImportDecl(node: ASTNode) : ASTWrapperPsiElement(node)
class GoFuncDecl(node: ASTNode) : ASTWrapperPsiElement(node)
class GoTypeDecl(node: ASTNode) : ASTWrapperPsiElement(node)
class GoVarDecl(node: ASTNode) : ASTWrapperPsiElement(node)
class GoConstDecl(node: ASTNode) : ASTWrapperPsiElement(node)
class GoBlock(node: ASTNode) : ASTWrapperPsiElement(node)

object GoPsiFactory {
  fun createElement(node: ASTNode): PsiElement = when (node.elementType) {
    GoElementTypes.PACKAGE_CLAUSE -> GoPackageClause(node)
    GoElementTypes.IMPORT_DECL -> GoImportDecl(node)
    GoElementTypes.FUNC_DECL -> GoFuncDecl(node)
    GoElementTypes.TYPE_DECL -> GoTypeDecl(node)
    GoElementTypes.VAR_DECL -> GoVarDecl(node)
    GoElementTypes.CONST_DECL -> GoConstDecl(node)
    GoElementTypes.BLOCK -> GoBlock(node)
    else -> ASTWrapperPsiElement(node)
  }
}
