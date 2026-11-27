package de.seuhd.codeslop.cli.lang

import de.seuhd.codeslop.cli.lang.kotlin.KotlinLanguage
import de.seuhd.codeslop.cli.lang.shell.ShellLanguage
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

class LoopsTest {
    @ParameterizedTest(name = "{1}")
    @MethodSource("loops")
    fun `finds whether the call to here lies in the body of a loop that waits for a condition`(
        language: LanguageAdapter,
        text: String,
        polling: Boolean
    ) {
        val file = SourceFile("a", language, text)

        assertThat(file.loops.polling(text.indexOf("here"))).isEqualTo(polling)
    }

    @Test
    fun `counts the header and the opening brace as part of the loop, and the code after it as outside`() {
        val text = "while (a) {\n}\nafter()"
        val file = SourceFile("a", KotlinLanguage(), text)

        assertThat(file.loops.polling(text.indexOf('{'))).isTrue()
        assertThat(file.loops.polling(text.indexOf("after"))).isFalse()
    }

    companion object {
        @JvmStatic
        fun loops(): List<Arguments> {
            val kotlin = KotlinLanguage()
            val shell = ShellLanguage()
            return listOf(
                Arguments.of(kotlin, "while (a) {\n    if (b) {\n        here()\n    }\n}", true),
                Arguments.of(kotlin, "do {\n    here()\n} while (a)", true),
                Arguments.of(kotlin, "for (x in xs) {\n    if (done) break\n    here()\n}", true),
                Arguments.of(kotlin, "for (x in xs) {\n    here()\n}", false),
                Arguments.of(kotlin, "repeat(3) {\n    here()\n}", false),
                Arguments.of(kotlin, "for (i = 0; i < n; i++) {\n    here()\n}", false),
                Arguments.of(kotlin, "for (x in xs) {\n}\nhere()", false),
                Arguments.of(kotlin, "if (a) {\n} else {\n    here()\n}", false),
                Arguments.of(kotlin, "xs.forEach {\n    here()\n}", false),
                Arguments.of(kotlin, "for (x in xs) println(\"{\")\nhere()", false),
                Arguments.of(shell, "while read l\ndo\n  here\ndone", true),
                Arguments.of(shell, "for f in a b; do\n  [ -f ready ] && break\n  here\ndone", true),
                Arguments.of(shell, "for f in a b; do\n  here\ndone", false),
                Arguments.of(shell, "for f in a b; do\n  echo\ndone\nhere", false),
                Arguments.of(shell, "if a; then\n  here\nfi", false),
                Arguments.of(shell, "echo \"a do it\"\nhere", false)
            )
        }
    }
}
