package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.check.Reasons
import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.config.Config

/**
 * The table `[rules]` of a configuration, which turns a rule on or off against its field `default` (ADR 021). A key
 * is `<rule ID> = true` or `false`, or a table `[rules.<rule ID>]` with `enabled`, `reason`, and the options of the
 * rule. A rule switches with all its variations, and its options apply to each of them (ADR 021). Turning off a rule
 * that is enabled by default needs a reason, which holds a letter (ADR 023). A value of the wrong type throws a
 * [de.seuhd.codeslop.cli.config.ConfigException] that names the key.
 */
class RuleSwitches(
    private val config: Config,
    private val catalog: Catalog = Catalog.bundled
) {
    private val table: Map<String, Any?> = config.table(RULES).values

    /** The rule IDs that `[rules]` names. */
    val named: Set<String> get() = table.keys

    /** The keys of `[rules]` that name a rule, without the rule IDs of variations and the unknown keys. */
    val rules: Set<String> get() = named.filter { it in catalog.ids && catalog.ruleOf(it) == it }.toSet()

    /** Whether the findings of [id], the rule ID of a rule or of a variation, count: the switch of its rule decides. */
    fun enabled(id: String): Boolean = catalog.ruleOf(id).let { switch(it) ?: catalog.enabledByDefault(it) }

    /** The options of the rule of [id] in its table `[rules.<rule ID>]`, or none without such a table. */
    fun options(id: String): Config {
        val rule = catalog.ruleOf(id)
        return if (table[rule] is Map<*, *>) config.table("$RULES.$rule") else Config.EMPTY
    }

    /** The reason that the table of the rule of [id] gives, trimmed, or an empty text. */
    fun reason(id: String): String = options(id).string(REASON)?.trim().orEmpty()

    /**
     * The problems of the table in the file [source]: a key that names no rule ID of the rule sets, a key that names a
     * variation instead of its rule, and a rule that is enabled by default and that the table turns off without a
     * reason.
     */
    fun problems(source: String): List<Issue> =
        named.sorted().flatMap { id ->
            val rule = catalog.ruleOf(id)
            listOfNotNull(
                Issue(source, null, "[rules] names $id, which is no rule ID of code-slop.", kind = UNKNOWN_RULE_ID)
                    .takeIf { id !in catalog.ids },
                Issue(
                    source,
                    null,
                    "[rules] names $id, a variation of $rule, which switches with its rule. Name $rule instead.",
                    kind = VARIATION
                ).takeIf { id in catalog.ids && rule != id },
                Issue(
                    source,
                    null,
                    "[rules.$id] turns off a rule that is enabled by default without a reason. Add a table " +
                        "[rules.$id] with enabled = false and reason = \"...\".",
                    kind = WITHOUT_REASON
                ).takeIf { id in rules && off(id) && !Reasons.given(reason(id)) }
            )
        }

    /** The row of each rule that the table in the file [source] turns off with a reason. */
    fun notes(source: String): List<String> =
        rules.sorted().filter { off(it) && Reasons.given(reason(it)) }.map {
            row(TURNED_OFF, "turns off $it: ${reason(it)}", source)
        }

    private fun off(id: String): Boolean = catalog.enabledByDefault(id) && switch(id) == false

    private fun switch(id: String): Boolean? =
        when (val value = table[id]) {
            is Boolean -> value
            is Map<*, *> -> config.bool("$RULES.$id.$ENABLED")
            null -> null
            else -> config.bool("$RULES.$id")
        }

    companion object {
        /** The table of the configuration. */
        const val RULES = "rules"

        /** The key of a table `[rules.<id>]` that turns the rule on or off. */
        const val ENABLED = "enabled"

        private const val REASON = "reason"
        private const val UNKNOWN_RULE_ID = "unknown-rule-id"
        private const val VARIATION = "variation-in-rules-table"
        private const val WITHOUT_REASON = "rule-turned-off-without-reason"
        private const val TURNED_OFF = "rule-turned-off"
    }
}
