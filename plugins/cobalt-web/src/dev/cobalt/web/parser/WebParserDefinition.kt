package dev.cobalt.web.parser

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
import dev.cobalt.web.lexer.WebLexer
import dev.cobalt.web.lexer.WebTokenTypes
import dev.cobalt.web.psi.WebFile
import dev.cobalt.web.psi.WebPsiFactory

class WebParserDefinition : ParserDefinition {
  override fun createLexer(project: Project?): Lexer = WebLexer()
  override fun createParser(project: Project?): PsiParser = WebParser()
  override fun getFileNodeType(): IFileElementType = WebElementTypes.FILE
  override fun getCommentTokens(): TokenSet = WebTokenTypes.COMMENTS
  override fun getStringLiteralElements(): TokenSet = WebTokenTypes.STRINGS
  override fun createElement(node: ASTNode): PsiElement = WebPsiFactory.createElement(node)
  override fun createFile(viewProvider: FileViewProvider): PsiFile = WebFile(viewProvider)
}
