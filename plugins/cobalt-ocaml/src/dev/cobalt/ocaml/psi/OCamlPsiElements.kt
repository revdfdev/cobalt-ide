package dev.cobalt.ocaml.psi

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.psi.PsiElement
import dev.cobalt.ocaml.parser.OCamlElementTypes

class OCamlLetBinding(node: ASTNode) : ASTWrapperPsiElement(node)
class OCamlTypeDecl(node: ASTNode) : ASTWrapperPsiElement(node)
class OCamlModuleDecl(node: ASTNode) : ASTWrapperPsiElement(node)
class OCamlOpenDecl(node: ASTNode) : ASTWrapperPsiElement(node)
class OCamlStructBlock(node: ASTNode) : ASTWrapperPsiElement(node)

object OCamlPsiFactory {
  fun createElement(node: ASTNode): PsiElement = when (node.elementType) {
    OCamlElementTypes.LET_BINDING -> OCamlLetBinding(node)
    OCamlElementTypes.TYPE_DECL -> OCamlTypeDecl(node)
    OCamlElementTypes.MODULE_DECL -> OCamlModuleDecl(node)
    OCamlElementTypes.OPEN_DECL -> OCamlOpenDecl(node)
    OCamlElementTypes.STRUCT_BLOCK -> OCamlStructBlock(node)
    else -> ASTWrapperPsiElement(node)
  }
}
