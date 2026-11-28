package de.seuhd.codeslop.cli.lang.python

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.StringForm
import de.seuhd.codeslop.cli.lang.Syntax

/** Python: `#` comments, triple-quoted strings, and tests in `test_*.py` or `*_test.py` files. */
class PythonLanguage : LanguageAdapter {
    override val id = "python"
    override val names = listOf("Python")
    override val extensions = setOf("py")
    override val interpreters = listOf("python")
    override val testPatterns = listOf(Regex("(^|/)test_[^/]*\\.py$"), Regex("_test\\.py$"))
    override val exampleTestPath = "test_example.py"
    override val syntax =
        Syntax.CLike(
            lineComments = listOf("#"),
            blockComment = null,
            nestedBlockComments = false,
            strings =
                listOf(
                    StringForm("\"\"\"", multiLine = true),
                    StringForm("'''", multiLine = true),
                    StringForm("\""),
                    StringForm("'")
                )
        )
}
