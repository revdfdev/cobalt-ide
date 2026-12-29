package dev.cobalt.ocaml.editor

import com.intellij.lang.BracePair
import com.intellij.lang.PairedBraceMatcher
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.IElementType
import dev.cobalt.ocaml.lexer.OCamlTokenTypes

class OCamlBraceMatcher : PairedBraceMatcher {
  private val pairs = arrayOf(
    BracePair(OCamlTokenTypes.LBRACE, OCamlTokenTypes.RBRACE, true),
    BracePair(OCamlTokenTypes.LBRACKET, OCamlTokenTypes.RBRACKET, false),
    BracePair(OCamlTokenTypes.LPAREN, OCamlTokenTypes.RPAREN, false),
    BracePair(OCamlTokenTypes.KW_STRUCT, OCamlTokenTypes.KW_END, true),
    BracePair(OCamlTokenTypes.KW_SIG, OCamlTokenTypes.KW_END, true),
    BracePair(OCamlTokenTypes.KW_BEGIN, OCamlTokenTypes.KW_END, true),
  )

  override fun getPairs(): Array<BracePair> = pairs
  override fun isPairedBracesAllowedBeforeType(lbraceType: IElementType, contextType: IElementType?): Boolean = true
  override fun getCodeConstructStart(file: PsiFile?, openingBraceOffset: Int): Int = openingBraceOffset
}
