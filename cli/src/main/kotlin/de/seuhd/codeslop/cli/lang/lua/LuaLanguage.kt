package de.seuhd.codeslop.cli.lang.lua

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.StringForm
import de.seuhd.codeslop.cli.lang.Syntax

/**
 * Lua: `--` line comments, block comments and strings in long brackets of any level, such as `--[==[ ]==]`, and tests
 * in `*_spec.lua` or `*_test.lua` files. The test scanner does not read the tests of Lua. No profile describes busted,
 * the test framework of Lua, so `repeats-production-text` cannot read its assertions, and
 * `tests-copied-production-function` cannot find the `end` of a function of Lua.
 */
class LuaLanguage : LanguageAdapter {
    override val id = "lua"
    override val names = listOf("Lua")
    override val extensions = setOf("lua")
    override val interpreters = listOf("lua", "luajit")
    override val testPatterns = listOf(Regex("_(spec|test)\\.lua$"))
    override val scanned get() = false
    override val exampleTestPath = "example_spec.lua"
    override val syntax =
        Syntax.CLike(
            lineComments = listOf("--"),
            blockComment = null,
            nestedBlockComments = false,
            strings = listOf(StringForm("\""), StringForm("'")),
            longBrackets = true
        )
}
