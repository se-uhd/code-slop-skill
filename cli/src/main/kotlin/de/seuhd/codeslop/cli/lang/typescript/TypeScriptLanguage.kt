package de.seuhd.codeslop.cli.lang.typescript

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.StringForm
import de.seuhd.codeslop.cli.lang.Syntax

/**
 * TypeScript and JavaScript: `*.test.*` and `*.spec.*` files, files under `__tests__`, and the configuration of
 * Playwright, which sets the retries of the tests. A `.tsx` or `.jsx` file can hold JSX elements.
 */
class TypeScriptLanguage : LanguageAdapter {
    override val id = "typescript"
    override val names = listOf("TypeScript", "JavaScript", "TS", "JS", "ECMAScript")
    override val extensions = setOf("ts", "tsx", "mts", "cts", "js", "jsx", "mjs", "cjs")
    override val exampleTestPath = "example.test.ts"
    override val generated = listOf("**/node_modules/**", "dist/**", "*.d.ts", "*.min.js")
    override val syntax =
        Syntax.CLike(
            lineComments = listOf("//"),
            blockComment = "/*" to "*/",
            nestedBlockComments = false,
            strings =
                listOf(
                    StringForm("`", multiLine = true, interpolation = $$"${" to "}"),
                    StringForm("\""),
                    StringForm("'")
                ),
            regexLiterals = true,
            jsx = setOf("tsx", "jsx")
        )
    override val testPatterns =
        listOf(
            Regex("\\.(test|spec)\\.[cm]?[jt]sx?$"),
            Regex("(^|/)__tests__/"),
            Regex("(^|/)playwright\\.config\\.[cm]?[jt]s$")
        )
}
