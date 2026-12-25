package de.seuhd.codeslop.cli.lang.kotlin

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.StringForm
import de.seuhd.codeslop.cli.lang.Syntax

/** Kotlin: tests under a source set whose name contains `test`, or in a file named like a test class. */
class KotlinLanguage : LanguageAdapter {
    override val id = "kotlin"
    override val typeArguments = true
    override val names = listOf("Kotlin")
    override val extensions = setOf("kt", "kts")
    override val generated = listOf("build/**", "**/.gradle/**")
    override val testPatterns = listOf(Regex("(^|/)src/[^/]*[tT]est[^/]*/"), Regex("(Test|Tests|Spec|IT)\\.kt$"))
    override val exampleTestPath = "src/test/kotlin/ExampleTest.kt"
    override val syntax =
        Syntax.CLike(
            lineComments = listOf("//"),
            blockComment = "/*" to "*/",
            nestedBlockComments = true,
            strings =
                listOf(
                    StringForm("`", escapes = false, literal = false),
                    StringForm(
                        "\"\"\"",
                        escapes = false,
                        multiLine = true,
                        interpolation = KOTLIN_INTERPOLATION,
                        names = "$",
                        lastOfRun = true,
                        interpolationPrefix = '$'
                    ),
                    StringForm("\"", interpolation = KOTLIN_INTERPOLATION, names = "$", interpolationPrefix = '$'),
                    StringForm("'")
                )
        )

    /**
     * `fun name(`, also with type parameters or a receiver, such as `fun Response.check(`. The type parameters and the
     * receiver end before the next `fun`, so that a line of many takes linear time.
     */
    override val functions =
        Regex(
            """\bfun[ \t]++(?:<(?:(?!\bfun[ \t])[^>\n])*+>[ \t]*+)?(?:(?:(?!\bfun[ \t])[\w.?*<>, ])+\.)?""" +
                """(?<name>\w+)(?=[ \t]*[<(])"""
        )
}

private val KOTLIN_INTERPOLATION = $$"${" to "}"
