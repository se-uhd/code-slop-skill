package de.seuhd.codeslop.cli.lang.go

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.StringForm
import de.seuhd.codeslop.cli.lang.Syntax

/** Go: tests in files that end with `_test.go`. */
class GoLanguage : LanguageAdapter {
    override val id = "go"
    override val names = listOf("Go", "golang", "go test", "go vet")
    override val extensions = setOf("go")
    override val generated = listOf("vendor/**")
    override val testPatterns = listOf(Regex("_test\\.go$"))
    override val exampleTestPath = "example_test.go"
    override val syntax =
        Syntax.CLike(
            lineComments = listOf("//"),
            blockComment = "/*" to "*/",
            nestedBlockComments = false,
            strings = listOf(StringForm("`", escapes = false, multiLine = true), StringForm("\""), StringForm("'"))
        )

    /** `func name(`, also of a method, such as `func (s *suite) check(`, or with type parameters. */
    override val functions =
        Regex("""\bfunc[ \t]++(?:\((?:(?!\bfunc[ \t])[^)\n])*+\)[ \t]*+)?(?<name>\w+)(?=[ \t]*[\[(])""")
}
