package dev.cobalt.erlang.psi

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.psi.PsiElement
import dev.cobalt.erlang.parser.ErlangElementTypes

class ErlangAttribute(node: ASTNode) : ASTWrapperPsiElement(node)
class ErlangForm(node: ASTNode) : ASTWrapperPsiElement(node)
class ErlangTuple(node: ASTNode) : ASTWrapperPsiElement(node)

object ErlangPsiFactory {
  fun createElement(node: ASTNode): PsiElement = when (node.elementType) {
    ErlangElementTypes.ATTRIBUTE -> ErlangAttribute(node)
    ErlangElementTypes.FORM -> ErlangForm(node)
    ErlangElementTypes.TUPLE -> ErlangTuple(node)
    else -> ASTWrapperPsiElement(node)
  }
}
