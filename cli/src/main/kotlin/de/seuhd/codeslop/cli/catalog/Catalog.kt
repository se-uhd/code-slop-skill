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

/** A general rule of a catalog, as `rules/<catalog>.toml` defines it. */
data class CatalogRule(
    val catalog: String,
    val id: String,
    val title: String,
    /** The detection class, or null when the field is missing or names no class, which the catalog check reports. */
    val detection: Detection?,
    /** Whether the scanner fails on more cases than the baseline allows, although the rule is heuristic. */
    val baseline: Boolean,
    val config: Config
)

/** The general rules of all catalogs. */
class Catalog(
    val rules: List<CatalogRule>
) {
    private val byId = rules.associateBy { it.id }

    operator fun get(id: String): CatalogRule? = byId[id]

    companion object {
        fun load(resources: Resources): Catalog =
            Catalog(
                resources.list("rules").filterKeys { it.endsWith(".toml") }.flatMap { (name, text) ->
                    val config = Config(Toml.parse(text))
                    config.tables("rule").map { rule ->
                        CatalogRule(
                            catalog = name.removeSuffix(".toml"),
                            id = rule.string("id").orEmpty(),
                            title = rule.string("title").orEmpty(),
                            detection = Detection.parse(rule.string("detection")),
                            baseline = rule.bool("baseline") ?: false,
                            config = rule
                        )
                    }
                }
            )

        val bundled: Catalog by lazy { load(Resources.bundled()) }
    }
}
