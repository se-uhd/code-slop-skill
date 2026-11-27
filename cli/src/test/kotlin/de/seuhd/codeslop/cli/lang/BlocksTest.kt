package de.seuhd.codeslop.cli.lang

import de.seuhd.codeslop.cli.lang.kotlin.KotlinLanguage
import de.seuhd.codeslop.cli.lang.shell.ShellLanguage
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

class BlocksTest {
    @ParameterizedTest(name = "{1}")
    @MethodSource("loops")
    fun `finds whether the call to here lies in the body of a loop`(
        language: LanguageAdapter,
        text: String,
        inLoop: Boolean
    ) {
        val file = SourceFile("a", language, text)

        assertThat(Blocks.inLoop(file, text.indexOf("here"))).isEqualTo(inLoop)
    }

    @Test
    fun `puts the brace that opens the body of a loop outside the body`() {
        val text = "for (x in xs) {\n}"

        assertThat(Blocks.inLoop(SourceFile("a", KotlinLanguage(), text), text.indexOf('{'))).isFalse()
    }

    companion object {
        @JvmStatic
        fun loops(): List<Arguments> {
            val kotlin = KotlinLanguage()
            val shell = ShellLanguage()
            return listOf(
                Arguments.of(kotlin, "for (x in xs) {\n    here()\n}", true),
                Arguments.of(kotlin, "while (a) {\n    if (b) {\n        here()\n    }\n}", true),
                Arguments.of(kotlin, "do {\n    here()\n} while (a)", true),
                Arguments.of(kotlin, "repeat(3) {\n    here()\n}", true),
                Arguments.of(kotlin, "for (x in xs) {\n}\nhere()", false),
                Arguments.of(kotlin, "if (a) {\n} else {\n    here()\n}", false),
                Arguments.of(kotlin, "xs.forEach {\n    here()\n}", false),
                Arguments.of(kotlin, "for (x in xs) println(\"{\")\nhere()", false),
                Arguments.of(shell, "for f in a b; do\n  here\ndone", true),
                Arguments.of(shell, "while read l\ndo\n  here\ndone", true),
                Arguments.of(shell, "for f in a b; do\n  echo\ndone\nhere", false),
                Arguments.of(shell, "if a; then\n  here\nfi", false),
                Arguments.of(shell, "echo \"a do it\"\nhere", false)
            )
        }
    }
}
