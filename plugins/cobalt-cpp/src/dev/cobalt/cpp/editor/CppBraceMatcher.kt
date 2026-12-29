package dev.cobalt.cpp.editor

import com.intellij.lang.BracePair
import com.intellij.lang.PairedBraceMatcher
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.IElementType
import dev.cobalt.cpp.lexer.CppTokenTypes

class CppBraceMatcher : PairedBraceMatcher {
  private val pairs = arrayOf(
    BracePair(CppTokenTypes.LBRACE, CppTokenTypes.RBRACE, true),
    BracePair(CppTokenTypes.LBRACKET, CppTokenTypes.RBRACKET, false),
    BracePair(CppTokenTypes.LPAREN, CppTokenTypes.RPAREN, false),
  )

  override fun getPairs(): Array<BracePair> = pairs
  override fun isPairedBracesAllowedBeforeType(lbraceType: IElementType, contextType: IElementType?): Boolean = true
  override fun getCodeConstructStart(file: PsiFile?, openingBraceOffset: Int): Int = openingBraceOffset
}
