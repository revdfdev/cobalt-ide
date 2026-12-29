package dev.cobalt.rust.psi

import com.intellij.extapi.psi.ASTWrapperPsiElement
import com.intellij.lang.ASTNode
import com.intellij.psi.PsiElement
import dev.cobalt.rust.parser.RustElementTypes

class RustFnItem(node: ASTNode) : ASTWrapperPsiElement(node)
class RustStructItem(node: ASTNode) : ASTWrapperPsiElement(node)
class RustEnumItem(node: ASTNode) : ASTWrapperPsiElement(node)
class RustTraitItem(node: ASTNode) : ASTWrapperPsiElement(node)
class RustImplItem(node: ASTNode) : ASTWrapperPsiElement(node)
class RustModItem(node: ASTNode) : ASTWrapperPsiElement(node)
class RustUseItem(node: ASTNode) : ASTWrapperPsiElement(node)
class RustTypeItem(node: ASTNode) : ASTWrapperPsiElement(node)
class RustConstItem(node: ASTNode) : ASTWrapperPsiElement(node)
class RustStaticItem(node: ASTNode) : ASTWrapperPsiElement(node)
class RustBlock(node: ASTNode) : ASTWrapperPsiElement(node)

object RustPsiFactory {
  fun createElement(node: ASTNode): PsiElement = when (node.elementType) {
    RustElementTypes.FN_ITEM -> RustFnItem(node)
    RustElementTypes.STRUCT_ITEM -> RustStructItem(node)
    RustElementTypes.ENUM_ITEM -> RustEnumItem(node)
    RustElementTypes.TRAIT_ITEM -> RustTraitItem(node)
    RustElementTypes.IMPL_ITEM -> RustImplItem(node)
    RustElementTypes.MOD_ITEM -> RustModItem(node)
    RustElementTypes.USE_ITEM -> RustUseItem(node)
    RustElementTypes.TYPE_ITEM -> RustTypeItem(node)
    RustElementTypes.CONST_ITEM -> RustConstItem(node)
    RustElementTypes.STATIC_ITEM -> RustStaticItem(node)
    RustElementTypes.BLOCK -> RustBlock(node)
    else -> ASTWrapperPsiElement(node)
  }
}
