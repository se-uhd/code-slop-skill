package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ExemptionExampleTest {
    private val plain = ExemptionExample(Config.EMPTY)

    private fun error(
        path: String,
        rule: String
    ) = ScanFinding(path, 1, rule, Severity.ERROR, "")

    @Test
    fun `takes the example from the first error that is no exemption-comment error`() {
        val lines = plain.lines(listOf(error("a.kt", "exemption-comment"), error("a.kt", "skip-without-reason")))

        assertThat(lines).anyMatch { "// ${plain.directive("skip-without-reason")}" in it }.noneMatch {
            plain.directive("exemption-comment") in
                it
        }
        assertThat(lines).anyMatch { "// ${plain.directive()}" in it }
    }

    @Test
    fun `shows only the form of an exemption comment when every error is an exemption-comment error`() {
        val lines = plain.lines(listOf(error("a.kt", "exemption-comment"), error("b.kt", "exemption-comment")))

        assertThat(lines).singleElement().asString().contains("// ${plain.directive()}")
    }

    @Test
    fun `shows the form of the exemption comment that the repository requires, per comment marker`() {
        val adr = ExemptionExample(Config(mapOf("exemptions" to mapOf("after" to listOf("ADR-\\d{3} ")))))

        val lines = adr.lines(listOf(error("a.kt", "exemption-comment"), error("t.bats", "fixed-sleep")))

        assertThat(adr.directive()).startsWith("ADR-NNN ").contains("<key>")
        assertThat(lines).hasSize(2)
        assertThat(lines[0]).contains("// ${adr.directive()}")
        assertThat(lines[1]).contains("# ${adr.directive("fixed-sleep")}")
    }

    @Test
    fun `shows no form of an exemption comment after errors of other rules`() {
        val lines = plain.lines(listOf(error("a.kt", "fixed-sleep")))

        assertThat(lines)
            .singleElement()
            .asString()
            .contains("// ${plain.directive("fixed-sleep")}")
            .doesNotContain("<key>")
    }
}
