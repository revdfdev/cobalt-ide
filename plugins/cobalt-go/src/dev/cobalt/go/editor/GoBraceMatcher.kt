package dev.cobalt.go.editor

import com.intellij.lang.BracePair
import com.intellij.lang.PairedBraceMatcher
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.IElementType
import dev.cobalt.go.lexer.GoTokenTypes

class GoBraceMatcher : PairedBraceMatcher {
  private val pairs = arrayOf(
    BracePair(GoTokenTypes.LBRACE, GoTokenTypes.RBRACE, true),
    BracePair(GoTokenTypes.LBRACKET, GoTokenTypes.RBRACKET, false),
    BracePair(GoTokenTypes.LPAREN, GoTokenTypes.RPAREN, false),
  )

  override fun getPairs(): Array<BracePair> = pairs
  override fun isPairedBracesAllowedBeforeType(lbraceType: IElementType, contextType: IElementType?): Boolean = true
  override fun getCodeConstructStart(file: PsiFile?, openingBraceOffset: Int): Int = openingBraceOffset
}
