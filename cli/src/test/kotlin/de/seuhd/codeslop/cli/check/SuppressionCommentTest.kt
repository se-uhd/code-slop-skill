package de.seuhd.codeslop.cli.check

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.StringForm
import de.seuhd.codeslop.cli.lang.Syntax
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class SuppressionCommentTest {
    private val known = setOf("neverfail-test", "fragile-test", "short-reference")
    private val bare = SuppressionComment(emptyList(), known)
    private val reference =
        SuppressionComment.from(Config(Toml.parse("[suppressions]\nafter = ['ADR-\\d{3} ']\n")), known)

    @Test
    fun `a suppression comment at the start of a line with known rules and a reason exempts these rules`() {
        val directive = bare.parse("code-slop: allow neverfail-test, fragile-test the fake answers late")

        assertThat(
            directive
        ).isEqualTo(
            SuppressionComment.Allow(
                "",
                false,
                setOf("neverfail-test", "fragile-test"),
                "the fake answers late"
            )
        )
    }

    @Test
    fun `a suppression comment without a rule, with an unknown rule, or without a reason is invalid`() {
        val directives =
            listOf(
                "code-slop: allow",
                "code-slop: allow the fake answers late",
                "code-slop: allow X9 some reason here",
                "code-slop: allow-file neverfail-test"
            ).map { bare.parse(it) }

        assertThat(directives.map { (it as? SuppressionComment.Invalid)?.kind }).containsExactly(
            "suppression-comment-without-rule-id",
            "suppression-comment-without-rule-id",
            "suppression-comment-with-unknown-rule-id",
            "suppression-comment-without-reason"
        )
    }

    @Test
    fun `the reason starts after the last key, also with a word that has a hyphen`() {
        val directive = bare.parse("code-slop: allow neverfail-test well-known fakes answer late")

        assertThat(directive).isEqualTo(
            SuppressionComment.Allow("", false, setOf("neverfail-test"), "well-known fakes answer late")
        )
    }

    @Test
    fun `an old rule ID is an unknown rule, as a misspelled key is`() {
        val old = bare.parse("code-slop: allow I5, neverfail-test the fake answers late")
        val misspelled = bare.parse("code-slop: allow always-passing-tests the fake answers late")

        assertThat(listOf(old, misspelled)).allMatch { it is SuppressionComment.Invalid }
        val message = (old as SuppressionComment.Invalid).message
        assertThat(message).contains("I5").doesNotContain("neverfail-test")
        assertThat(message.replace("I5", "<name>"))
            .isEqualTo((misspelled as SuppressionComment.Invalid).message.replace("always-passing-tests", "<name>"))
    }

    @Test
    fun `a suppression comment after other text is invalid, unless the repository names that text as a form`() {
        val after = "ADR-024 code-slop: allow neverfail-test the record states the reason"

        assertThat(bare.parse(after)).isInstanceOf(SuppressionComment.Invalid::class.java)
        assertThat(reference.parse(after)).isInstanceOf(SuppressionComment.Allow::class.java)
        assertThat(reference.parse("code-slop: allow neverfail-test the record states the reason"))
            .isInstanceOf(SuppressionComment.Invalid::class.java)
    }

    @Test
    fun `a misplaced suppression comment shows the form of the repository`() {
        val jira = SuppressionComment.from(Config(Toml.parse("[suppressions]\nafter = ['JIRA-\\d+ ']\n")), known)

        val directive = jira.parse("code-slop: allow neverfail-test the record states the reason")

        assertThat((directive as SuppressionComment.Invalid).message).contains("JIRA-N ").doesNotContain("ADR-NNN")
        assertThat(
            jira.directive("neverfail-test")
        ).isEqualTo("JIRA-N code-slop: allow neverfail-test <reason>")
    }

    @Test
    fun `a misplaced suppression comment names the configuration file that sets the form, where the form has one`() {
        val toml = Toml.parse("[suppressions]\nafter = ['ADR-\\d{3} ']\n")
        val named = SuppressionComment.from(Config(toml, name = "config/code-slop.toml"), known)
        val line = "code-slop: allow neverfail-test the record states the reason"

        val invalid = listOf(named, reference).map { (it.parse(line) as SuppressionComment.Invalid).message }

        assertThat(invalid[0]).contains("config/code-slop.toml")
        assertThat(invalid[1]).doesNotContain("code-slop.toml")
    }

    @Test
    fun `the form of the repository shows a text that its pattern matches, with N for a digit, before code-slop`() {
        val forms =
            mapOf(
                "ADR-\\d{3} " to "ADR-NNN ",
                "JIRA-\\d+ " to "JIRA-N ",
                "External: \\S+ " to "External: <link> ",
                "\\s*//" to "//",
                "ADRs?\\s+\\d+\\. " to "ADRs N. ",
                "\\(#\\d+\\) " to "(#N) "
            )
        val shown = { patterns: List<String> ->
            SuppressionComment(patterns.map(::Regex), known).directive().removeSuffix(DIRECTIVE)
        }

        val examples = forms.mapValues { [pattern, _] -> shown(listOf(pattern)) }

        assertThat(examples).isEqualTo(forms)
        assertThat(examples).allSatisfy { pattern, example ->
            assertThat(Regex(pattern).matches(example.replace('N', '0'))).isTrue()
        }
        assertThat(shown(listOf("(?:TODO|FIXME) ", "\\S* "))).isEqualTo("<(?:TODO|FIXME) >")
        assertThat(shown(listOf("\\S* ", "ADR-\\d{3} "))).isEqualTo("ADR-NNN ")
    }

    @Test
    fun `the lines of a comment lose their markers before the suppression comment is read`() {
        val comment = "/**\n * One line.\n * code-slop: allow-file short-reference the license text stays verbatim */"
        val found = bare.find(comment, Languages.byId("kotlin")!!.syntax)

        assertThat(found.map { it.first to (it.directive as SuppressionComment.Allow).file }).containsExactly(2 to true)
    }

    @Test
    fun `a directive keeps the text before it, which a misplaced one names only where the repository sets a form`() {
        val misplaced = bare.parse("ADR-024 code-slop: allow neverfail-test the record states the reason")
        val placed = reference.parse("ADR-024 code-slop: allow neverfail-test the record states the reason")

        assertThat(misplaced?.prefix).isEqualTo("ADR-024 ")
        assertThat((misplaced as SuppressionComment.Invalid).message).doesNotContain("[suppressions]")
        assertThat(placed?.prefix).isEqualTo("ADR-024 ")
    }

    @Test
    fun `the long brackets of a Lua comment are markers, and a shell comment has only the hash`() {
        val lua =
            bare.find(
                "--[==[ code-slop: allow neverfail-test the record states the reason ]==]",
                Languages.byId("lua")!!.syntax
            )
        val syntax = Languages.byId("shell")!!.syntax
        val shell = bare.find("## code-slop: allow neverfail-test the record states the reason", syntax)
        val slashes = bare.find("// code-slop: allow neverfail-test the record states the reason", syntax)

        assertThat(lua.map { it.directive }).singleElement().isInstanceOf(SuppressionComment.Allow::class.java)
        assertThat(shell.map { it.directive }).singleElement().isInstanceOf(SuppressionComment.Allow::class.java)
        assertThat(slashes.map { it.directive }).singleElement().isInstanceOf(SuppressionComment.Invalid::class.java)
    }

    @Test
    fun `the markers of a comment are those of its language, also one that no supported language uses`() {
        val percent = Syntax.CLike(listOf("%"), null, nestedBlockComments = false, strings = listOf(StringForm("\"")))

        val found = bare.find("%% code-slop: allow neverfail-test the record states the reason", percent)
        val other = bare.find("; code-slop: allow neverfail-test the record states the reason", percent)

        assertThat(found.map { it.first to (it.directive as SuppressionComment.Allow).rules })
            .containsExactly(0 to setOf("neverfail-test"))
        assertThat(other.map { it.directive }).allMatch { it is SuppressionComment.Invalid }.hasSize(1)
    }

    private companion object {
        const val DIRECTIVE = "code-slop: allow <rule ID> <reason>"
    }
}
