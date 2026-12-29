package dev.cobalt.cpp.parser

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
import dev.cobalt.cpp.lexer.CppLexer
import dev.cobalt.cpp.lexer.CppTokenTypes
import dev.cobalt.cpp.psi.CppFile
import dev.cobalt.cpp.psi.CppPsiFactory

class CppParserDefinition : ParserDefinition {
  override fun createLexer(project: Project?): Lexer = CppLexer()
  override fun createParser(project: Project?): PsiParser = CppParser()
  override fun getFileNodeType(): IFileElementType = CppElementTypes.FILE
  override fun getCommentTokens(): TokenSet = CppTokenTypes.COMMENTS
  override fun getStringLiteralElements(): TokenSet = CppTokenTypes.STRINGS
  override fun createElement(node: ASTNode): PsiElement = CppPsiFactory.createElement(node)
  override fun createFile(viewProvider: FileViewProvider): PsiFile = CppFile(viewProvider)
}
