package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml

/** How a check can report the findings of a rule or a variation. */
enum class Detection {
    /** The check decides each finding. */
    DETERMINISTIC,

    /** The check reports warnings that a review judges, or counts them against a baseline. */
    HEURISTIC,

    /** Only a review can report the findings. */
    JUDGMENT;

    companion object {
        /** The value that [value] names, ignoring case, or null for a missing or unknown value. */
        fun parse(value: String?): Detection? = entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
    }
}

/**
 * A rule of a rule set, as `rules/<rule set>.toml` defines it, or a variation of a rule, as a table
 * `[[rule.variation]]` of the rule defines it. [id] is the rule ID that a finding reports: for a variation, its own
 * rule ID or that of its rule (ADR 018).
 */
data class CatalogRule(
    val catalog: String,
    val id: String,
    val title: String,
    /**
     * The value of the field `detection`, or null when it is missing or unknown, which the check of the
     * rule sets reports.
     */
    val detection: Detection?,
    /** Whether the check fails on more findings than the baseline allows, although the rule is heuristic. */
    val baseline: Boolean,
    val config: Config,
    /** The ID of the rule category, from the field `category`, or null in a rule set without rule categories. */
    val category: String? = null,
    /** The ID of the rule of a variation, or null for a rule. */
    val variationOf: String? = null,
    /**
     * Whether the rule is enabled by default, from the field `default` (`on` or `off`), or null when the field is
     * missing, which means on, or unknown. A variation takes the value of its rule (ADR 021).
     */
    val default: Boolean? = null
) {
    /** Whether this is a variation with a rule ID of its own. */
    val ownId: Boolean get() = variationOf != null && config.string("id") != null
}

/** A rule category of a rule set, as a table `[[category]]` defines it, with its [id]. */
data class CatalogCategory(
    val catalog: String,
    val id: String,
    val title: String
)

/** The rules, their variations, and the rule categories of all rule sets. */
class Catalog(
    val rules: List<CatalogRule>,
    val categories: List<CatalogCategory> = emptyList(),
    val variations: List<CatalogRule> = emptyList()
) {
    private val byId = rules.associateBy { it.id }

    /** The rules and the variations, each rule before its variations. */
    val all: List<CatalogRule> =
        rules.flatMap { rule -> listOf(rule) + variationsOfRule(rule.id) }

    /** The rule IDs that a finding can report: those of the rules and those of the variations. */
    val ids: Set<String> = all.map { it.id }.toSet()

    /** The rule with [id], without its variations. */
    operator fun get(id: String): CatalogRule? = byId[id]

    /** The rules and variations whose findings report [id]. */
    fun reporting(id: String): List<CatalogRule> = all.filter { it.id == id }

    /** The variations of the rule with the rule ID [rule]. */
    fun variationsOfRule(rule: String): List<CatalogRule> = variations.filter { it.variationOf == rule }

    /** The variations whose findings report [id], without the rule of that ID. */
    fun variationsOf(id: String): List<CatalogRule> = reporting(id).filter { it.variationOf != null }

    /** The rule ID of the rule that switches [id]: the rule of a variation, or [id] for a rule or an unknown ID. */
    fun ruleOf(id: String): String = if (id in byId) id else variationsOf(id).firstOrNull()?.variationOf ?: id

    /** Whether the rule of [id] is on in a repository whose `[rules]` does not name it, as a rule without `default`. */
    fun enabledByDefault(id: String): Boolean = byId[ruleOf(id)]?.default ?: true

    /** Whether a finding of [id] counts against the baseline, because a rule or a variation of it does. */
    fun baseline(id: String): Boolean = reporting(id).any { it.baseline }

    companion object {
        fun load(resources: Resources): Catalog {
            val sources =
                resources.list("rules").filterKeys { it.endsWith(".toml") }.map { [name, text] ->
                    name.removeSuffix(".toml") to Config(Toml.parse(text))
                }
            val rules =
                sources.flatMap { [name, config] ->
                    config.tables("rule").map {
                        rule(name, it, it.string("id").orEmpty(), it.string(CATEGORY)).copy(default = default(it))
                    }
                }
            val variations =
                sources.flatMap { [name, config] ->
                    config.tables("rule").flatMap { rule ->
                        val id = rule.string("id").orEmpty()
                        rule.tables("variation").map {
                            rule(name, it, it.string("id") ?: id, it.string(CATEGORY) ?: rule.string(CATEGORY), id)
                                .copy(default = default(rule))
                        }
                    }
                }
            return Catalog(
                rules,
                sources.flatMap { [name, config] ->
                    config.tables(CATEGORY).map { category ->
                        CatalogCategory(
                            name,
                            category.string("id").orEmpty(),
                            category.string("title").orEmpty()
                        )
                    }
                },
                variations
            )
        }

        private fun rule(
            catalog: String,
            config: Config,
            id: String,
            category: String?,
            variationOf: String? = null
        ): CatalogRule =
            CatalogRule(
                catalog = catalog,
                id = id,
                title = config.string("title").orEmpty(),
                detection = Detection.parse(config.string("detection")),
                baseline = config.bool("baseline") ?: false,
                config = config,
                category = category,
                variationOf = variationOf
            )

        val bundled: Catalog by lazy { load(Resources.bundled()) }

        /** The values of the field `default` with their meaning. */
        val DEFAULTS = mapOf("on" to true, "off" to false)

        private fun default(config: Config): Boolean? = DEFAULTS[config.string(DEFAULT)]

        /** The field of a rule that states whether it is enabled by default. */
        const val DEFAULT = "default"

        private const val CATEGORY = "category"
    }
}

/** The noun phrase with which a message of the check of the rule sets introduces the ID of a rule category. */
const val RULE_CATEGORY = "the rule category"
