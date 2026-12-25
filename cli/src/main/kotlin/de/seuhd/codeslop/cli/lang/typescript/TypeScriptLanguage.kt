package de.seuhd.codeslop.cli.lang.typescript

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.LoadPaths
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.lang.StringForm
import de.seuhd.codeslop.cli.lang.Syntax

/**
 * TypeScript and JavaScript: `*.test.*` and `*.spec.*` files, files under `__tests__`, and the Playwright
 * configuration, which sets the test retries. A `.tsx` or `.jsx` file can hold JSX elements. A file calls the functions
 * of the modules that it imports by a relative path.
 */
class TypeScriptLanguage : LanguageAdapter {
    override val id = "typescript"
    override val typeArguments = true
    override val typeArgumentWords = setOf("async", "function", "as", "satisfies", "new", "yield")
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

    /**
     * `function name(`, and a constant or a variable that holds a function, such as `const check = (x) =>`. A
     * parameter may hold one level of parentheses, such as the type `() => boolean`. A type annotation ends before the
     * next `const`, `let`, or `var`, so that a line of many takes linear time.
     */
    override val functions =
        Regex(
            """(?:\bfunction\b[ \t]*\*?[ \t]*(?=[\w$]+[ \t]*[<(])|\b(?:const|let|var)[ \t]++(?=[\w$]+[ \t]*""" +
                """(?::$TYPE)?=[ \t]*(?:async\b[ \t]*)?(?:function\b|\((?:[^()]|\([^()]*\))*\)[ \t]*""" +
                """(?::$TYPE)?=>|[\w$]+[ \t]*=>)))(?<name>[\w$]+)"""
        )

    /**
     * The modules that [file] imports by a relative path: the file of the path, with `.ts` in place of its extension
     * or after it, or the `index.ts` of its directory. A relative path starts at [file], whatever the [testDirectory].
     */
    override fun loads(
        file: SourceFile,
        testDirectory: String
    ): List<Regex> =
        file.imports.relative.mapNotNull { module ->
            LoadPaths.resolve(LoadPaths.directory(file.path), module)?.let { path ->
                val stem = if ('.' in path.substringAfterLast('/')) path.substringBeforeLast('.') else path
                LoadPaths.exactly(listOf(path, "$stem.ts", "$path.ts", "$path/index.ts"))
            }
        }
}

private const val TYPE = """(?:(?!\b(?:const|let|var)[ \t])[^=\n])+"""
