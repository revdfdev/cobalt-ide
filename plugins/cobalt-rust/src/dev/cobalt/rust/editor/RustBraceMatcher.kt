package dev.cobalt.rust.editor

import com.intellij.lang.BracePair
import com.intellij.lang.PairedBraceMatcher
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.IElementType
import dev.cobalt.rust.lexer.RustTokenTypes

class RustBraceMatcher : PairedBraceMatcher {
  private val pairs = arrayOf(
    BracePair(RustTokenTypes.LBRACE, RustTokenTypes.RBRACE, true),
    BracePair(RustTokenTypes.LBRACKET, RustTokenTypes.RBRACKET, false),
    BracePair(RustTokenTypes.LPAREN, RustTokenTypes.RPAREN, false),
  )

  override fun getPairs(): Array<BracePair> = pairs
  override fun isPairedBracesAllowedBeforeType(lbraceType: IElementType, contextType: IElementType?): Boolean = true
  override fun getCodeConstructStart(file: PsiFile?, openingBraceOffset: Int): Int = openingBraceOffset
}
