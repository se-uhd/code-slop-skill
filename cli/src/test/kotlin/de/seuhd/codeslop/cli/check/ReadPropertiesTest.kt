package de.seuhd.codeslop.cli.check

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.lang.CommentLanguages
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.kotlin.KotlinLanguage
import de.seuhd.codeslop.cli.lang.python.PythonLanguage
import de.seuhd.codeslop.cli.mutation.MutationReport
import de.seuhd.codeslop.cli.mutation.Summary
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** The properties of parsed results, such as a suppression comment or a mutation summary. */
class ReadPropertiesTest {
    private fun config(toml: String) = Config(Toml.parse(toml))

    @Test
    fun `a suppression comment gives its rules and reason, an invalid one its message, and each the text before it`() {
        val reference =
            SuppressionComment.from(
                config("[suppressions]\nafter = ['ADR-\\d{3} ']\n"),
                setOf("neverfail-test")
            )

        val allow =
            reference.parse(
                "ADR-020 code-slop: allow neverfail-test the lock order is the requirement"
            ) as SuppressionComment.Allow
        val invalid =
            reference.parse(
                "code-slop: allow neverfail-test the order is required"
            ) as SuppressionComment.Invalid

        assertThat(listOf(allow.prefix, allow.rules, allow.reason))
            .containsExactly("ADR-020 ", setOf("neverfail-test"), "the lock order is the requirement")
        assertThat(invalid.prefix).isEmpty()
        assertThat(invalid.message).contains("ADR-NNN")
    }

    @Test
    fun `a summary gives the reason why the killing tests of a report are unknown`() {
        val summary =
            Summary.of(MutationReport("pitest", emptyList(), emptyList(), "the report lists no killing tests"))

        assertThat(summary.unknownKillingTests).isEqualTo("the report lists no killing tests")
    }

    @Test
    fun `a language gives its names and the path of an example test, or none`() {
        val languages: List<LanguageAdapter> = listOf(PythonLanguage(), KotlinLanguage(), CommentLanguages.APPLESCRIPT)

        assertThat(languages.map { it.exampleTestPath })
            .containsExactly("test_example.py", "src/test/kotlin/ExampleTest.kt", null)
        assertThat(languages.map { it.names })
            .containsExactly(listOf("Python"), listOf("Kotlin"), listOf("applescript"))
        val plain =
            object : LanguageAdapter {
                override val id = "plain"
                override val extensions = setOf("txt")
                override val testPatterns = emptyList<Regex>()
                override val syntax = PythonLanguage().syntax
            }
        assertThat(plain.names).containsExactly("plain")
    }
}
