package dev.cobalt.erlang.editor

import com.intellij.lang.BracePair
import com.intellij.lang.PairedBraceMatcher
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.IElementType
import dev.cobalt.erlang.lexer.ErlangTokenTypes

class ErlangBraceMatcher : PairedBraceMatcher {
  private val pairs = arrayOf(
    BracePair(ErlangTokenTypes.LBRACE, ErlangTokenTypes.RBRACE, true),
    BracePair(ErlangTokenTypes.LBRACKET, ErlangTokenTypes.RBRACKET, false),
    BracePair(ErlangTokenTypes.LPAREN, ErlangTokenTypes.RPAREN, false),
    BracePair(ErlangTokenTypes.KW_BEGIN, ErlangTokenTypes.KW_END, true),
    BracePair(ErlangTokenTypes.KW_CASE, ErlangTokenTypes.KW_END, true),
    BracePair(ErlangTokenTypes.KW_IF, ErlangTokenTypes.KW_END, true),
    BracePair(ErlangTokenTypes.KW_TRY, ErlangTokenTypes.KW_END, true),
    BracePair(ErlangTokenTypes.KW_FUN, ErlangTokenTypes.KW_END, true),
    BracePair(ErlangTokenTypes.KW_RECEIVE, ErlangTokenTypes.KW_END, true),
    BracePair(ErlangTokenTypes.KW_MAYBE, ErlangTokenTypes.KW_END, true),
  )

  override fun getPairs(): Array<BracePair> = pairs
  override fun isPairedBracesAllowedBeforeType(lbraceType: IElementType, contextType: IElementType?): Boolean = true
  override fun getCodeConstructStart(file: PsiFile?, openingBraceOffset: Int): Int = openingBraceOffset
}
