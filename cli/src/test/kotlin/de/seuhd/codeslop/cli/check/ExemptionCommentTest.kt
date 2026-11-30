package de.seuhd.codeslop.cli.check

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.StringForm
import de.seuhd.codeslop.cli.lang.Syntax
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ExemptionCommentTest {
    private val known = setOf("always-passing-test", "skip-without-reason", "short-pointer")
    private val bare = ExemptionComment(emptyList(), known)
    private val pointer =
        ExemptionComment.from(Config(Toml.parse("[exemptions]\nafter = ['ADR-\\d{3} ']\n")), known)

    @Test
    fun `an exemption comment at the start of a line with known rules and a reason exempts these rules`() {
        val directive = bare.parse("code-slop: allow always-passing-test, skip-without-reason the fake answers late")

        assertThat(
            directive
        ).isEqualTo(
            ExemptionComment.Allow(
                "",
                false,
                setOf("always-passing-test", "skip-without-reason"),
                "the fake answers late"
            )
        )
    }

    @Test
    fun `an exemption comment without a rule, with an unknown rule, or without a reason is invalid`() {
        val directives =
            listOf(
                "code-slop: allow",
                "code-slop: allow X9 some reason here",
                "code-slop: allow-file always-passing-test why"
            ).map { bare.parse(it) }

        assertThat(directives).allMatch { it is ExemptionComment.Invalid }
    }

    @Test
    fun `the reason starts after the last key, also with a word that has a hyphen`() {
        val directive = bare.parse("code-slop: allow always-passing-test well-known fakes answer late")

        assertThat(directive).isEqualTo(
            ExemptionComment.Allow("", false, setOf("always-passing-test"), "well-known fakes answer late")
        )
    }

    @Test
    fun `an old rule ID is an unknown rule, as a misspelled key is`() {
        val old = bare.parse("code-slop: allow I5, skip-without-reason the fake answers late")
        val misspelled = bare.parse("code-slop: allow always-passing-tests the fake answers late")

        assertThat(listOf(old, misspelled)).allMatch { it is ExemptionComment.Invalid }
        val message = (old as ExemptionComment.Invalid).message
        assertThat(message).contains("I5").doesNotContain("skip-without-reason")
        assertThat(message.replace("I5", "<name>"))
            .isEqualTo((misspelled as ExemptionComment.Invalid).message.replace("always-passing-tests", "<name>"))
    }

    @Test
    fun `an exemption comment after other text is invalid, unless the repository names that text as a form`() {
        val after = "ADR-024 code-slop: allow skip-without-reason the record states the reason"

        assertThat(bare.parse(after)).isInstanceOf(ExemptionComment.Invalid::class.java)
        assertThat(pointer.parse(after)).isInstanceOf(ExemptionComment.Allow::class.java)
        assertThat(pointer.parse("code-slop: allow skip-without-reason the record states the reason"))
            .isInstanceOf(ExemptionComment.Invalid::class.java)
    }

    @Test
    fun `a misplaced exemption comment shows the form of the repository`() {
        val jira = ExemptionComment.from(Config(Toml.parse("[exemptions]\nafter = ['JIRA-\\d+ ']\n")), known)

        val directive = jira.parse("code-slop: allow skip-without-reason the record states the reason")

        assertThat((directive as ExemptionComment.Invalid).message).contains("JIRA-N ").doesNotContain("ADR-NNN")
        assertThat(
            jira.directive("skip-without-reason")
        ).isEqualTo("JIRA-N code-slop: allow skip-without-reason <reason>")
    }

    @Test
    fun `the lines of a comment lose their markers before the exemption comment is read`() {
        val comment = "/**\n * One line.\n * code-slop: allow-file short-pointer the license text stays verbatim */"
        val found = bare.find(comment, Languages.byId("kotlin")!!.syntax)

        assertThat(found.map { it.first to (it.directive as ExemptionComment.Allow).file }).containsExactly(2 to true)
    }

    @Test
    fun `a directive keeps the text before it, which a misplaced one names only where the repository sets a form`() {
        val misplaced = bare.parse("ADR-024 code-slop: allow skip-without-reason the record states the reason")
        val follows = pointer.parse("ADR-024 code-slop: follows src/a.ts#apply sha256:0a1b")

        assertThat(misplaced?.prefix).isEqualTo("ADR-024 ")
        assertThat((misplaced as ExemptionComment.Invalid).message).doesNotContain("[exemptions]")
        assertThat(follows?.prefix).isEqualTo("ADR-024 ")
    }

    @Test
    fun `the long brackets of a Lua comment are markers, and a shell comment has only the hash`() {
        val lua =
            bare.find(
                "--[==[ code-slop: allow skip-without-reason the record states the reason ]==]",
                Languages.byId("lua")!!.syntax
            )
        val shell = bare.find("## code-slop: allow skip-without-reason the record states the reason", Syntax.Shell)
        val slashes = bare.find("// code-slop: allow skip-without-reason the record states the reason", Syntax.Shell)

        assertThat(lua.map { it.directive }).singleElement().isInstanceOf(ExemptionComment.Allow::class.java)
        assertThat(shell.map { it.directive }).singleElement().isInstanceOf(ExemptionComment.Allow::class.java)
        assertThat(slashes.map { it.directive }).singleElement().isInstanceOf(ExemptionComment.Invalid::class.java)
    }

    @Test
    fun `the markers of a comment are those of its language, also one that no bundled language uses`() {
        val percent = Syntax.CLike(listOf("%"), null, nestedBlockComments = false, strings = listOf(StringForm("\"")))

        val found = bare.find("%% code-slop: allow skip-without-reason the record states the reason", percent)
        val other = bare.find("; code-slop: allow skip-without-reason the record states the reason", percent)

        assertThat(found.map { it.first to (it.directive as ExemptionComment.Allow).rules })
            .containsExactly(0 to setOf("skip-without-reason"))
        assertThat(other.map { it.directive }).allMatch { it is ExemptionComment.Invalid }.hasSize(1)
    }

    @Test
    fun `a follows marker names a path and a function`() {
        assertThat(bare.parse("code-slop: follows src/a.ts#apply sha256:0a1b")).isInstanceOf(
            ExemptionComment.Follows::class.java
        )
        assertThat(bare.parse("code-slop: follows")).isNull()
    }
}
