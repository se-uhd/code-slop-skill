package de.seuhd.codeslop.cli.lang.typescript

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.StringForm
import de.seuhd.codeslop.cli.lang.Syntax

/** TypeScript and JavaScript: `*.test.*` and `*.spec.*` files and files under `__tests__`. */
class TypeScriptLanguage : LanguageAdapter {
    override val id = "typescript"
    override val names = listOf("TypeScript", "JavaScript", "TS", "JS", "ECMAScript")
    override val extensions = setOf("ts", "tsx", "mts", "cts", "js", "jsx", "mjs", "cjs")
    override val testPatterns = listOf(Regex("\\.(test|spec)\\.[cm]?[jt]sx?$"), Regex("(^|/)__tests__/"))
    override val exampleTestPath = "example.test.ts"
    override val syntax =
        Syntax.CLike(
            lineComments = listOf("//"),
            blockComment = "/*" to "*/",
            nestedBlockComments = false,
            strings =
                listOf(
                    StringForm("`", multiLine = true, interpolation = "\${" to "}"),
                    StringForm("\""),
                    StringForm("'")
                ),
            regexLiterals = true
        )
}
