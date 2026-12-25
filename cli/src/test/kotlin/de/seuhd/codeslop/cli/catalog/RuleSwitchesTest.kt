package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.ConfigException
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.support.OutputRows
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

/** The table `[rules]`, which turns the rules of the rule sets on or off against their field `default` (ADR 021). */
class RuleSwitchesTest {
    private fun rule(
        id: String,
        default: Boolean?,
        variationOf: String? = null
    ) = CatalogRule(
        "tests",
        id,
        id,
        Detection.JUDGMENT,
        false,
        Config.EMPTY,
        variationOf = variationOf,
        default = default
    )

    private val catalog =
        Catalog(
            listOf(rule("flaky-test", true), rule("back-door", false), rule("neverfail-test", null)),
            variations = listOf(rule("fixed-wait", true, "flaky-test"), rule("slow-fake", true, "back-door"))
        )

    private fun switches(toml: String) = RuleSwitches(Config(Toml.parse(toml)), catalog)

    @Test
    fun `applies the default of each rule to its variations`() {
        val none = switches("")

        assertThat(listOf("flaky-test", "fixed-wait", "back-door", "slow-fake").map(none::enabled))
            .containsExactly(true, true, false, false)
        assertThat(none.problems("code-slop.toml")).isEmpty()
        assertThat(none.notes("code-slop.toml")).isEmpty()
    }

    @Test
    fun `turns a rule on or off with a boolean or a table, and needs a reason only to turn off a default`() {
        val switches =
            switches(
                "[rules]\nback-door = true\nneverfail-test = false\n" +
                    "[rules.flaky-test]\nenabled = false\nreason = \"the clock of the tests is real\"\n"
            )

        assertThat(listOf("flaky-test", "fixed-wait", "back-door", "slow-fake").map(switches::enabled))
            .containsExactly(false, false, true, true)
        val problems = switches.problems("code-slop.toml")
        val notes = switches.notes("code-slop.toml")
        assertThat(problems.map { it.path to it.kind })
            .containsExactly("code-slop.toml" to "rule-turned-off-without-reason")
        assertThat(problems.single().message).contains("neverfail-test")
        assertThat(OutputRows.placesAndKinds(notes.joinToString("\n")))
            .containsExactly("code-slop.toml" to "rule-turned-off")
        assertThat(notes.single()).contains("flaky-test", "the clock of the tests is real")
    }

    @Test
    fun `switches a variation with its rule, gives it the options of its rule, and refuses a switch of its own`() {
        val switches =
            switches(
                "[rules]\nfixed-wait = false\n[rules.slow-fake]\nenabled = true\n" +
                    "[rules.flaky-test]\nexclude = [\"a/**\"]\nreason = \"generated\"\n"
            )

        assertThat(listOf("fixed-wait", "slow-fake").map(switches::enabled)).containsExactly(true, false)
        assertThat(switches.options("fixed-wait").strings("exclude")).containsExactly("a/**")
        assertThat(switches.rules).containsExactly("flaky-test")
        val problems = switches.problems("code-slop.toml")
        assertThat(problems.map { it.path to it.kind }).containsOnly("code-slop.toml" to "variation-in-rules-table")
        assertThat(problems.map { it.message }).satisfiesExactly(
            { assertThat(it).contains("fixed-wait", "flaky-test") },
            { assertThat(it).contains("slow-fake", "back-door") }
        )
        assertThat(switches.notes("code-slop.toml")).isEmpty()
    }

    @Test
    fun `refuses a key that names no rule ID and a blank reason, and gives the options only of a table`() {
        val switches =
            switches(
                "[rules]\nfixed-wiat = false\n[rules.flaky-test]\nenabled = false\nreason = \"  \"\n" +
                    "exclude = [\"a/**\"]\n"
            )

        val problems = switches.problems("code-slop.toml")
        assertThat(problems.map { it.path to it.kind }).containsExactly(
            "code-slop.toml" to "unknown-rule-id",
            "code-slop.toml" to "rule-turned-off-without-reason"
        )
        assertThat(problems.map { it.message }).satisfiesExactly(
            { assertThat(it).contains("fixed-wiat") },
            { assertThat(it).contains("flaky-test") }
        )
        assertThat(switches.options("flaky-test").strings("exclude")).containsExactly("a/**")
        assertThat(switches.options("fixed-wiat")).isEqualTo(Config.EMPTY)
        assertThat(switches.enabled("fixed-wiat")).isFalse()
    }

    @Test
    fun `counts a reason without a letter as none`() {
        val switches = switches("[rules.flaky-test]\nenabled = false\nreason = \"--\"\n")

        val problems = switches.problems("code-slop.toml")
        assertThat(problems.map { it.path to it.kind })
            .containsExactly("code-slop.toml" to "rule-turned-off-without-reason")
        assertThat(problems.single().message).contains("flaky-test")
        assertThat(switches.notes("code-slop.toml")).isEmpty()
    }

    @Test
    fun `refuses a switch of the wrong type`() {
        assertThatThrownBy { switches("[rules]\nflaky-test = \"off\"\n").enabled("flaky-test") }
            .isInstanceOf(ConfigException::class.java)
            .hasMessageContaining("flaky-test")
        assertThatThrownBy { switches("[rules.flaky-test]\nenabled = \"off\"\n").enabled("flaky-test") }
            .isInstanceOf(ConfigException::class.java)
            .hasMessageContaining("enabled")
        assertThatThrownBy { switches("rules = \"off\"\n") }
            .isInstanceOf(ConfigException::class.java)
            .hasMessageContaining("rules")
    }
}
