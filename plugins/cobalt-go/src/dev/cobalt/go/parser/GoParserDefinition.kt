package dev.cobalt.go.parser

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
import dev.cobalt.go.lexer.GoLexer
import dev.cobalt.go.lexer.GoTokenTypes
import dev.cobalt.go.psi.GoFile
import dev.cobalt.go.psi.GoPsiFactory

class GoParserDefinition : ParserDefinition {
  override fun createLexer(project: Project?): Lexer = GoLexer()

  override fun createParser(project: Project?): PsiParser = GoParser()

  override fun getFileNodeType(): IFileElementType = GoElementTypes.FILE

  override fun getCommentTokens(): TokenSet = GoTokenTypes.COMMENTS

  override fun getStringLiteralElements(): TokenSet = GoTokenTypes.STRINGS

  override fun createElement(node: ASTNode): PsiElement = GoPsiFactory.createElement(node)

  override fun createFile(viewProvider: FileViewProvider): PsiFile = GoFile(viewProvider)
}
