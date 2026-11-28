package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ExemptionExampleTest {
    private fun error(
        path: String,
        rule: String
    ) = ScanFinding(path, 1, rule, Severity.ERROR, "")

    @Test
    fun `takes the example from the first error that is no invalid exemption comment`() {
        val lines = ExemptionExample(Config.EMPTY).lines(listOf(error("a.kt", "ALLOW"), error("a.kt", "N5")))

        assertThat(lines).anyMatch { "// code-slop: allow N5 <reason>" in it }.noneMatch { "allow ALLOW" in it }
        assertThat(lines).anyMatch { "// code-slop: allow <ID> <reason>" in it }
    }

    @Test
    fun `shows only the form of an exemption comment when every error is an invalid one`() {
        val lines = ExemptionExample(Config.EMPTY).lines(listOf(error("a.kt", "ALLOW"), error("b.kt", "ALLOW")))

        assertThat(lines).singleElement().asString().contains("// code-slop: allow <ID> <reason>")
    }

    @Test
    fun `shows the form of the exemption comment that the repository requires, per comment marker`() {
        val config = Config(mapOf("exemptions" to mapOf("after" to listOf("ADR-\\d{3} "))))

        val lines = ExemptionExample(config).lines(listOf(error("a.kt", "ALLOW"), error("t.bats", "I5")))

        assertThat(lines).hasSize(2)
        assertThat(lines[0]).contains("// ADR-NNN code-slop: allow <ID> <reason>")
        assertThat(lines[1]).contains("# ADR-NNN code-slop: allow I5 <reason>")
    }

    @Test
    fun `shows no form of an exemption comment for valid errors`() {
        val lines = ExemptionExample(Config.EMPTY).lines(listOf(error("a.kt", "I5")))

        assertThat(lines)
            .singleElement()
            .asString()
            .contains("// code-slop: allow I5 <reason>")
            .doesNotContain("<ID>")
    }
}
