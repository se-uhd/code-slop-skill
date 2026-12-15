package de.seuhd.codeslop.cli.check

import de.seuhd.codeslop.cli.checks.comments.CommentPolicy
import de.seuhd.codeslop.cli.checks.commit.CommitFormat
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.applescript.AppleScriptLanguage
import de.seuhd.codeslop.cli.lang.lua.LuaLanguage
import de.seuhd.codeslop.cli.lang.python.PythonLanguage
import de.seuhd.codeslop.cli.mutation.MutationReport
import de.seuhd.codeslop.cli.mutation.Summary
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** The properties of parsed results, such as an exemption comment, a commit format, or a mutation summary. */
class ReadPropertiesTest {
    private fun config(toml: String) = Config(Toml.parse(toml))

    @Test
    fun `an exemption comment gives its rules and reason, an invalid one its message, and each the text before it`() {
        val pointer =
            ExemptionComment.from(
                config("[exemptions]\nafter = ['ADR-\\d{3} ']\n"),
                setOf("skip-without-reason")
            )

        val allow =
            pointer.parse(
                "ADR-020 code-slop: allow skip-without-reason the lock order is the requirement"
            ) as ExemptionComment.Allow
        val invalid =
            pointer.parse(
                "code-slop: allow skip-without-reason the order is required"
            ) as ExemptionComment.Invalid

        assertThat(listOf(allow.prefix, allow.rules, allow.reason))
            .containsExactly("ADR-020 ", setOf("skip-without-reason"), "the lock order is the requirement")
        assertThat(invalid.prefix).isEmpty()
        assertThat(invalid.message).contains("ADR-NNN")
    }

    @Test
    fun `a follows marker gives the text before it`() {
        val directive =
            ExemptionComment(emptyList(), emptySet()).parse("code-slop: follows src/a.kt#total sha256:0123456789ab")

        assertThat((directive as ExemptionComment.Follows).prefix).isEmpty()
    }

    @Test
    fun `the commit format and the comment policy give the scopes and the draft flag of the configuration`() {
        val format =
            CommitFormat.from(
                config("scopes = [\"cli\"]\nscope-required = true\nscope-directories = [\"plugins\"]\n")
            )
        val policy = CommentPolicy.from(config("draft-flag = true\n"))

        assertThat(listOf(format.scopes, format.scopeRequired, format.scopeDirectories))
            .containsExactly(listOf("cli"), true, listOf("plugins"))
        assertThat(policy.draftFlag).isTrue()
    }

    @Test
    fun `a summary gives the reason why the killing tests of a report are unknown`() {
        val summary = Summary.of(MutationReport("pit", emptyList(), emptyList(), "the report lists no killing tests"))

        assertThat(summary.unknownKillingTests).isEqualTo("the report lists no killing tests")
    }

    @Test
    fun `a language gives its names and the path of an example test, or none`() {
        val languages: List<LanguageAdapter> = listOf(PythonLanguage(), LuaLanguage(), AppleScriptLanguage())

        assertThat(languages.map { it.exampleTestPath }).containsExactly("test_example.py", "example_spec.lua", null)
        assertThat(languages.map { it.names }).allSatisfy { assertThat(it).isNotEmpty() }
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
