package dev.cobalt.ocaml.parser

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
import dev.cobalt.ocaml.lexer.OCamlLexer
import dev.cobalt.ocaml.lexer.OCamlTokenTypes
import dev.cobalt.ocaml.psi.OCamlFile
import dev.cobalt.ocaml.psi.OCamlPsiFactory

class OCamlParserDefinition : ParserDefinition {
  override fun createLexer(project: Project?): Lexer = OCamlLexer()
  override fun createParser(project: Project?): PsiParser = OCamlParser()
  override fun getFileNodeType(): IFileElementType = OCamlElementTypes.FILE
  override fun getCommentTokens(): TokenSet = OCamlTokenTypes.COMMENTS
  override fun getStringLiteralElements(): TokenSet = OCamlTokenTypes.STRINGS
  override fun createElement(node: ASTNode): PsiElement = OCamlPsiFactory.createElement(node)
  override fun createFile(viewProvider: FileViewProvider): PsiFile = OCamlFile(viewProvider)
}
