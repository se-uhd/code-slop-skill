package de.seuhd.codeslop.cli.check

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.StringForm
import de.seuhd.codeslop.cli.lang.Syntax
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ExemptionCommentTest {
    private val known = setOf("T3", "N5", "CM2")
    private val bare = ExemptionComment(emptyList(), known)
    private val pointer =
        ExemptionComment.from(Config(Toml.parse("[exemptions]\nafter = ['ADR-\\d{3} ']\n")), known)

    @Test
    fun `an exemption comment at the start of a line with known rules and a reason exempts these rules`() {
        val directive = bare.parse("code-slop: allow T3, N5 the fake answers late")

        assertThat(directive).isEqualTo(ExemptionComment.Allow("", false, setOf("T3", "N5"), "the fake answers late"))
    }

    @Test
    fun `an exemption comment without a rule, with an unknown rule, or without a reason is invalid`() {
        val directives =
            listOf("code-slop: allow", "code-slop: allow X9 some reason here", "code-slop: allow-file T3 why")
                .map { bare.parse(it) }

        assertThat(directives).allMatch { it is ExemptionComment.Invalid }
    }

    @Test
    fun `an exemption comment after other text is invalid, unless the repository names that text as a form`() {
        val after = "ADR-024 code-slop: allow N5 the record states the reason"

        assertThat(bare.parse(after)).isInstanceOf(ExemptionComment.Invalid::class.java)
        assertThat(pointer.parse(after)).isInstanceOf(ExemptionComment.Allow::class.java)
        assertThat(pointer.parse("code-slop: allow N5 the record states the reason"))
            .isInstanceOf(ExemptionComment.Invalid::class.java)
    }

    @Test
    fun `a misplaced exemption comment shows the form of the repository`() {
        val jira = ExemptionComment.from(Config(Toml.parse("[exemptions]\nafter = ['JIRA-\\d+ ']\n")), known)

        val directive = jira.parse("code-slop: allow N5 the record states the reason")

        assertThat((directive as ExemptionComment.Invalid).message).contains("JIRA-N ").doesNotContain("ADR-NNN")
        assertThat(jira.directive("N5")).isEqualTo("JIRA-N code-slop: allow N5 <reason>")
    }

    @Test
    fun `the lines of a comment lose their markers before the exemption comment is read`() {
        val comment = "/**\n * One line.\n * code-slop: allow-file CM2 the license text stays verbatim */"
        val found = bare.find(comment, Languages.byId("kotlin")!!.syntax)

        assertThat(found.map { it.index to (it.value as ExemptionComment.Allow).file }).containsExactly(2 to true)
    }

    @Test
    fun `the markers of a comment are those of its language, also one that no bundled language uses`() {
        val percent = Syntax.CLike(listOf("%"), null, nestedBlockComments = false, strings = listOf(StringForm("\"")))

        val found = bare.find("%% code-slop: allow N5 the record states the reason", percent)
        val other = bare.find("; code-slop: allow N5 the record states the reason", percent)

        assertThat(found.map { it.index to (it.value as ExemptionComment.Allow).rules })
            .containsExactly(0 to setOf("N5"))
        assertThat(other.map { it.value }).allMatch { it is ExemptionComment.Invalid }.hasSize(1)
    }

    @Test
    fun `a follows marker names a path and a function`() {
        assertThat(bare.parse("code-slop: follows src/a.ts#apply sha256:0a1b")).isInstanceOf(
            ExemptionComment.Follows::class.java
        )
        assertThat(bare.parse("code-slop: follows")).isNull()
    }
}
