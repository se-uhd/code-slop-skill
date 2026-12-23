package de.seuhd.codeslop.cli.lang.python

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.StringForm
import de.seuhd.codeslop.cli.lang.Syntax

/**
 * Python: `#` comments, triple-quoted strings, and tests in `test_*.py` or `*_test.py` files. The replacement fields
 * of an f-string or a t-string are code, a string literal that is a statement of its own is a docstring, and a block
 * is indented. `scan-tests` and the other checks skip the packages that a project vendors or installs, such as
 * `_vendor`.
 */
class PythonLanguage : LanguageAdapter {
    override val id = "python"
    override val names = listOf("Python")
    override val extensions = setOf("py")
    override val interpreters = listOf("python")
    override val testPatterns = listOf(Regex("(^|/)test_[^/]*\\.py$"), Regex("_test\\.py$"))
    override val exampleTestPath = "test_example.py"
    override val generated =
        listOf(
            "**/_vendor/**",
            "**/site-packages/**",
            "**/.venv/**",
            "venv/**",
            ".tox/**",
            ".nox/**",
            "__pypackages__/**"
        )
    override val reserved =
        setOf(
            "and",
            "or",
            "not",
            "assert",
            "elif",
            "del",
            "raise",
            "with",
            "except",
            "lambda",
            "pass",
            "global",
            "nonlocal",
            "from",
            "finally",
            "break",
            "continue"
        )
    override val syntax =
        Syntax.CLike(
            lineComments = listOf("#"),
            blockComment = null,
            nestedBlockComments = false,
            strings = QUOTES.flatMap { forms(it) },
            docstrings = true,
            indentedBlocks = true
        )

    private fun forms(quote: String): List<StringForm> {
        val multiLine = quote.length > 1
        val fields = StringForm(quote, multiLine = multiLine, interpolation = "{" to "}", fields = true)
        return listOf(
            fields.copy(prefixes = FORMAT, namedEscapes = true),
            fields.copy(prefixes = RAW_FORMAT),
            StringForm(quote, multiLine = multiLine)
        )
    }

    private companion object {
        private val QUOTES = listOf("\"\"\"", "'''", "\"", "'")
        private val FORMAT = listOf("f", "t")
        private val RAW_FORMAT = listOf("rf", "fr", "rt", "tr")
    }
}
