package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

/** `Patterns` reads the literal parts of the regular expressions that a test compares. */
class PatternsTest {
    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = ';',
        value = [
            "refused the token.*\\/pi device add <name> [0-9a-f]{64}; refused the token # /pi device add <name>",
            "^status 422: the file has active content$; status 422: the file has active content",
            "\\.zip is not in the list; .zip is not in the list",
            "(?:one|two) colou?r of (?<x>the|a) cart\\b; one # two # colo # r of # the # a # cart",
            "a\\d+ b\\nc [^]x] d{2,3} e+; a # b c",
            "[unterminated;",
            "one two[0-9]three four; one two # three four",
            "a[\\]x]b c; a # b c",
            "one two\\; one two\\",
            "one two(?; one two",
            "one word{2} more words; one wor # more words",
            "one word{2 more; one wor"
        ]
    )
    fun `splits a regular expression at its operators and drops the escapes of literal characters`(
        source: String,
        parts: String?
    ) {
        assertThat(Patterns.parts(source)).isEqualTo(parts?.split(" # ").orEmpty())
    }

    @Test
    fun `knows a regex literal and the pattern of a call that builds a regular expression`() {
        val typescript =
            source("a.test.ts", "assert.match(s, /a.*b/);\nconst r = new RegExp(\"c.*d\");\nf(\"e.*f\");\n")
        val kotlin = source("ATest.kt", "val r = Regex(\"a.*b\")\nval s = \"c / d\"\n")
        val python = source("test_a.py", "r = re.compile(r\"a.*b\")\ns = \"c.*d\"\n")

        assertThat(patterns(typescript)).containsExactly("a.*b", "c.*d")
        assertThat(patterns(kotlin)).containsExactly("a.*b")
        assertThat(patterns(python)).containsExactly("a.*b")
    }

    private fun source(
        path: String,
        text: String
    ) = SourceFile(path, Languages.of(path) { text }!!, text)

    private fun patterns(file: SourceFile): List<String> {
        val patterns = Patterns(file)
        return file.strings.filter(patterns::matches).map { file.text.substring(it.range) }
    }
}
