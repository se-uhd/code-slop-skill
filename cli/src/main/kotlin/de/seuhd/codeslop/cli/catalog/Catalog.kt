package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml

/** How the scanner can find the cases of a rule. */
enum class Detection {
    /** The scanner decides each case. */
    DETERMINISTIC,

    /** The scanner reports candidates that a review judges, or counts them against a baseline. */
    HEURISTIC,

    /** Only a review can find the cases. */
    JUDGMENT;

    companion object {
        /** The class that [value] names, ignoring case, or null for a missing or unknown value. */
        fun parse(value: String?): Detection? = entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
    }
}

/** A general rule of a catalog, as `rules/<catalog>.toml` defines it. Its key [id] names it everywhere. */
data class CatalogRule(
    val catalog: String,
    val id: String,
    val title: String,
    /**
     * The detection class, or null when the field is missing or does not name a class, which the catalog check reports.
     */
    val detection: Detection?,
    /** Whether the scanner fails on more cases than the baseline allows, although the rule is heuristic. */
    val baseline: Boolean,
    val config: Config,
    /** The key of the group of the rule, from the field `group`, or null in a catalog without groups. */
    val group: String? = null
)

/** A group of the rules of a catalog, as a table `[[group]]` defines it, with its key [id]. */
data class CatalogGroup(
    val catalog: String,
    val id: String,
    val title: String,
    val config: Config
)

/** The general rules and the groups of all catalogs. */
class Catalog(
    val rules: List<CatalogRule>,
    val groups: List<CatalogGroup> = emptyList()
) {
    private val byId = rules.associateBy { it.id }

    operator fun get(id: String): CatalogRule? = byId[id]

    companion object {
        fun load(resources: Resources): Catalog {
            val sources =
                resources.list("rules").filterKeys { it.endsWith(".toml") }.map { (name, text) ->
                    name.removeSuffix(".toml") to Config(Toml.parse(text))
                }
            return Catalog(
                sources.flatMap { (name, config) ->
                    config.tables("rule").map { rule ->
                        CatalogRule(
                            catalog = name,
                            id = rule.string("id").orEmpty(),
                            title = rule.string("title").orEmpty(),
                            detection = Detection.parse(rule.string("detection")),
                            baseline = rule.bool("baseline") ?: false,
                            config = rule,
                            group = rule.string("group")
                        )
                    }
                },
                sources.flatMap { (name, config) ->
                    config.tables("group").map { group ->
                        CatalogGroup(name, group.string("id").orEmpty(), group.string("title").orEmpty(), group)
                    }
                }
            )
        }

        val bundled: Catalog by lazy { load(Resources.bundled()) }
    }
}
