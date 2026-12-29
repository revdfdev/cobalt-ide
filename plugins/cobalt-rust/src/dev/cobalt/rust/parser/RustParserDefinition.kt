package dev.cobalt.rust.parser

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
import dev.cobalt.rust.lexer.RustLexer
import dev.cobalt.rust.lexer.RustTokenTypes
import dev.cobalt.rust.psi.RustFile
import dev.cobalt.rust.psi.RustPsiFactory

class RustParserDefinition : ParserDefinition {
  override fun createLexer(project: Project?): Lexer = RustLexer()
  override fun createParser(project: Project?): PsiParser = RustParser()
  override fun getFileNodeType(): IFileElementType = RustElementTypes.FILE
  override fun getCommentTokens(): TokenSet = RustTokenTypes.COMMENTS
  override fun getStringLiteralElements(): TokenSet = RustTokenTypes.STRINGS
  override fun createElement(node: ASTNode): PsiElement = RustPsiFactory.createElement(node)
  override fun createFile(viewProvider: FileViewProvider): PsiFile = RustFile(viewProvider)
}
