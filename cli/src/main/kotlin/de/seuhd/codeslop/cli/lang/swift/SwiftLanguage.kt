package de.seuhd.codeslop.cli.lang.swift

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.StringForm
import de.seuhd.codeslop.cli.lang.Syntax

/** Swift: tests under a `Tests` directory or in a file named like a test case. */
class SwiftLanguage : LanguageAdapter {
    override val id = "swift"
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
                    StringForm("#\"\"\"", "\"\"\"#", escapes = false, multiLine = true),
                    StringForm("\"\"\"", multiLine = true, interpolation = SWIFT_INTERPOLATION),
                    StringForm("#\"", "\"#", escapes = false),
                    StringForm("\"", interpolation = SWIFT_INTERPOLATION)
                )
        )
}

private val SWIFT_INTERPOLATION = "\\(" to ")"
