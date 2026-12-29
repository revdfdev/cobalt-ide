package dev.cobalt.erlang.highlighting

import com.intellij.icons.AllIcons
import com.intellij.openapi.editor.colors.TextAttributesKey
import com.intellij.openapi.fileTypes.SyntaxHighlighter
import com.intellij.openapi.options.colors.AttributesDescriptor
import com.intellij.openapi.options.colors.ColorDescriptor
import com.intellij.openapi.options.colors.ColorSettingsPage
import dev.cobalt.erlang.ErlangBundle
import javax.swing.Icon

class ErlangColorSettingsPage : ColorSettingsPage {
  private val descriptors = arrayOf(
    AttributesDescriptor(ErlangBundle.message("erlang.color.keyword"), ErlangHighlighterColors.KEYWORD),
    AttributesDescriptor(ErlangBundle.message("erlang.color.atom"), ErlangHighlighterColors.ATOM),
    AttributesDescriptor(ErlangBundle.message("erlang.color.variable"), ErlangHighlighterColors.VARIABLE),
    AttributesDescriptor(ErlangBundle.message("erlang.color.macro"), ErlangHighlighterColors.MACRO),
    AttributesDescriptor(ErlangBundle.message("erlang.color.number"), ErlangHighlighterColors.NUMBER),
    AttributesDescriptor(ErlangBundle.message("erlang.color.string"), ErlangHighlighterColors.STRING),
    AttributesDescriptor(ErlangBundle.message("erlang.color.comment"), ErlangHighlighterColors.COMMENT),
    AttributesDescriptor(ErlangBundle.message("erlang.color.operator"), ErlangHighlighterColors.OPERATOR),
    AttributesDescriptor(ErlangBundle.message("erlang.color.braces"), ErlangHighlighterColors.BRACES),
    AttributesDescriptor(ErlangBundle.message("erlang.color.brackets"), ErlangHighlighterColors.BRACKETS),
    AttributesDescriptor(ErlangBundle.message("erlang.color.parentheses"), ErlangHighlighterColors.PARENTHESES),
    AttributesDescriptor(ErlangBundle.message("erlang.color.punctuation"), ErlangHighlighterColors.PUNCTUATION),
  )

  override fun getIcon(): Icon = AllIcons.General.Language
  override fun getHighlighter(): SyntaxHighlighter = ErlangSyntaxHighlighter()
  override fun getDemoText(): String = """
    %% Cobalt Erlang sample
    -module(cobalt_worker).
    -behaviour(gen_server).

    -export([start_link/1, init/1, handle_call/3]).

    -define(DEFAULT_TIMEOUT, 5000).

    start_link(Port) ->
        gen_server:start_link({local, ?MODULE}, ?MODULE, [Port], []).

    init([Port]) ->
        {ok, #{port => Port, status => ready}}.

    handle_call(ping, _From, State) ->
        {reply, {pong, "ok"}, State, ?DEFAULT_TIMEOUT}.
  """.trimIndent()

  override fun getAdditionalHighlightingTagToDescriptorMap(): Map<String, TextAttributesKey>? = null
  override fun getAttributeDescriptors(): Array<AttributesDescriptor> = descriptors
  override fun getColorDescriptors(): Array<ColorDescriptor> = ColorDescriptor.EMPTY_ARRAY
  override fun getDisplayName(): String = ErlangBundle.message("erlang.color.settings.display.name")
}
