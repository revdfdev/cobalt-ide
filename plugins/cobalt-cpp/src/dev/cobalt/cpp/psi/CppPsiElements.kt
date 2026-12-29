package dev.cobalt.cpp.psi

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.psi.PsiElement
import dev.cobalt.cpp.parser.CppElementTypes

class CppNamespaceDecl(node: ASTNode) : ASTWrapperPsiElement(node)
class CppClassDecl(node: ASTNode) : ASTWrapperPsiElement(node)
class CppStructDecl(node: ASTNode) : ASTWrapperPsiElement(node)
class CppEnumDecl(node: ASTNode) : ASTWrapperPsiElement(node)
class CppTemplateDecl(node: ASTNode) : ASTWrapperPsiElement(node)
class CppBlock(node: ASTNode) : ASTWrapperPsiElement(node)

object CppPsiFactory {
  fun createElement(node: ASTNode): PsiElement = when (node.elementType) {
    CppElementTypes.NAMESPACE_DECL -> CppNamespaceDecl(node)
    CppElementTypes.CLASS_DECL -> CppClassDecl(node)
    CppElementTypes.STRUCT_DECL -> CppStructDecl(node)
    CppElementTypes.ENUM_DECL -> CppEnumDecl(node)
    CppElementTypes.TEMPLATE_DECL -> CppTemplateDecl(node)
    CppElementTypes.BLOCK -> CppBlock(node)
    else -> ASTWrapperPsiElement(node)
  }
}
