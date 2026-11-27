package de.seuhd.codeslop.cli.lang.lua

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.StringForm
import de.seuhd.codeslop.cli.lang.Syntax

/** Lua: `--` line comments, `--[[ ]]` block comments, and tests in `*_spec.lua` or `*_test.lua` files. */
class LuaLanguage : LanguageAdapter {
    override val id = "lua"
    override val names = listOf("Lua")
    override val extensions = setOf("lua")
    override val testPatterns = listOf(Regex("_(spec|test)\\.lua$"))
    override val exampleTestPath = "example_spec.lua"
    override val syntax =
        Syntax.CLike(
            lineComments = listOf("--"),
            blockComment = "--[[" to "]]",
            nestedBlockComments = false,
            strings =
                listOf(
                    StringForm("[[", "]]", escapes = false, multiLine = true),
                    StringForm("\""),
                    StringForm("'")
                )
        )
}
