package dev.cobalt.web.editor

import com.intellij.lang.BracePair
import com.intellij.lang.PairedBraceMatcher
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.IElementType
import dev.cobalt.web.lexer.WebTokenTypes

class WebBraceMatcher : PairedBraceMatcher {
  private val pairs = arrayOf(
    BracePair(WebTokenTypes.LBRACE, WebTokenTypes.RBRACE, true),
    BracePair(WebTokenTypes.LBRACKET, WebTokenTypes.RBRACKET, false),
    BracePair(WebTokenTypes.LPAREN, WebTokenTypes.RPAREN, false),
  )

  override fun getPairs(): Array<BracePair> = pairs
  override fun isPairedBracesAllowedBeforeType(lbraceType: IElementType, contextType: IElementType?): Boolean = true
  override fun getCodeConstructStart(file: PsiFile?, openingBraceOffset: Int): Int = openingBraceOffset
}
