package dev.cobalt.erlang.parser

import com.intellij.lang.ASTNode
import com.intellij.lang.ParserDefinition
import com.intellij.lang.PsiParser
import com.intellij.lexer.Lexer
import com.intellij.openapi.project.Project
import com.intellij.psi.FileViewProvider
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.tree.IFileElementType
import com.intellij.psi.tree.TokenSet
import dev.cobalt.erlang.lexer.ErlangLexer
import dev.cobalt.erlang.lexer.ErlangTokenTypes
import dev.cobalt.erlang.psi.ErlangFile
import dev.cobalt.erlang.psi.ErlangPsiFactory

class ErlangParserDefinition : ParserDefinition {
  override fun createLexer(project: Project?): Lexer = ErlangLexer()
  override fun createParser(project: Project?): PsiParser = ErlangParser()
  override fun getFileNodeType(): IFileElementType = ErlangElementTypes.FILE
  override fun getCommentTokens(): TokenSet = ErlangTokenTypes.COMMENTS
  override fun getStringLiteralElements(): TokenSet = ErlangTokenTypes.STRINGS
  override fun createElement(node: ASTNode): PsiElement = ErlangPsiFactory.createElement(node)
  override fun createFile(viewProvider: FileViewProvider): PsiFile = ErlangFile(viewProvider)
}
