package de.seuhd.codeslop.cli.lang.swift

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.StringForm
import de.seuhd.codeslop.cli.lang.Syntax

/** Swift: tests under a `Tests` directory or in a file named like a test case. */
class SwiftLanguage : LanguageAdapter {
    override val id = "swift"
    override val typeArguments = true
    override val names = listOf("Swift")
    override val extensions = setOf("swift")
    override val generated = listOf(".build/**")
    override val testPatterns = listOf(Regex("(^|/)Tests/"), Regex("Tests?\\.swift$"))
    override val exampleTestPath = "Tests/ExampleTests.swift"
    override val syntax =
        Syntax.CLike(
            lineComments = listOf("//"),
            blockComment = "/*" to "*/",
            nestedBlockComments = true,
            strings =
                listOf(
                    StringForm("\"\"\"", multiLine = true, interpolation = SWIFT_INTERPOLATION),
                    StringForm("\"", interpolation = SWIFT_INTERPOLATION)
                ),
            rawHashes = true
        )

    /** `func name(`, also with type parameters. */
    override val functions = Regex("""\bfunc[ \t]+(?<name>\w+)(?=[ \t]*[<(])""")
}

private val SWIFT_INTERPOLATION = "\\(" to ")"
