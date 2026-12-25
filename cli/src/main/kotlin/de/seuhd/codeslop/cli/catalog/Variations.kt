package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.check.Issue

// ADR-018 the value of detection, the detectors of a rule ID, and the variation that each profile entry names
internal class Variations(
    private val catalog: Catalog,
    private val profiles: List<Profile>,
    private val detectorRules: Set<String>
) {
    fun issues(): List<Issue> =
        buildList {
            addAll(titles())
            addAll(detection())
            addAll(defaults())
            addAll(entries())
        }

    // ADR-021 a rule without the field default is enabled by default, and a variation switches with its rule
    private fun defaults(): List<Issue> =
        catalog.all.mapNotNull { rule ->
            val value = rule.config.string(Catalog.DEFAULT)
            val allowed = Catalog.DEFAULTS.keys.joinToString()
            val message =
                when {
                    value == null -> null
                    rule.variationOf != null -> "a variation takes the field default of its rule"
                    value !in Catalog.DEFAULTS -> "the field default holds '$value', not one of $allowed"
                    else -> null
                }
            message?.let { Issue(path(rule), null, "${name(rule)}: $it", kind = INVALID_FIELD) }
        }

    private fun titles(): List<Issue> =
        catalog.ids.flatMap { id ->
            catalog.variationsOf(id).groupBy { it.title }.filterValues { it.size > 1 }.keys.map {
                Issue("rules/", null, "$id: defines the variation \"$it\" more than once", kind = DUPLICATE_TITLE)
            }
        }

    private fun detection(): List<Issue> =
        catalog.all.mapNotNull { rule ->
            val value = rule.config.string("detection").orEmpty()
            val message = "${name(rule)}: the field detection holds '$value', not one of $CLASSES"
            Issue(path(rule), null, message, kind = INVALID_FIELD).takeIf { rule.detection == null }
        } +
            catalog.ids.mapNotNull { id ->
                val rules = catalog.reporting(id)
                val path = path(rules.first())
                when {
                    id in detectorRules && rules.all { it.detection == Detection.JUDGMENT } -> {
                        Issue(path, null, "$id: a judgment rule has a detector", kind = JUDGMENT_DETECTOR)
                    }

                    // ADR-018 a rule ID whose findings count against the baseline has no deterministic variation
                    rules.any { it.baseline } && rules.any { it.detection == Detection.DETERMINISTIC } -> {
                        Issue(
                            path,
                            null,
                            "$id: counts against the baseline and has a deterministic variation",
                            kind = DETERMINISTIC_BASELINE
                        )
                    }

                    else -> {
                        null
                    }
                }
            }

    private fun entries(): List<Issue> =
        profiles.flatMap { profile ->
            val path = "profiles/${profile.id}/profile.toml"
            val natives = profile.config.tables("native")
            val covered = natives.flatMap { it.strings("covers").orEmpty() }
            val refs = (profile.entries + profile.notApplicable).filter { it.id in catalog.ids }
            refs.mapNotNull(::variation).map { Issue(path, null, it, kind = UNKNOWN_TITLE) } +
                natives
                    .flatMap { it.strings("variations").orEmpty() }
                    .filter { title ->
                        covered.none { id -> catalog.variationsOf(id).any { it.title == title } }
                    }.map { Issue(path, null, "names the unknown variation \"$it\" of a tool", kind = UNKNOWN_TITLE) }
        }

    private fun variation(ref: Profile.Ref): String? {
        val variations = catalog.variationsOf(ref.id)
        return when {
            ref.variation == null && variations.size > 1 -> {
                "names ${ref.id}, which ${variations.size} variations report, without the title of one in variation"
            }

            ref.variation != null && variations.none { it.title == ref.variation } -> {
                "names the variation \"${ref.variation}\", which does not report ${ref.id}"
            }

            else -> {
                null
            }
        }
    }

    private fun path(rule: CatalogRule): String = "rules/${rule.catalog}.toml"

    private companion object {
        private val CLASSES = Detection.entries.joinToString(", ") { it.name.lowercase() }
        const val INVALID_FIELD = "invalid-rule-field"
        const val DUPLICATE_TITLE = "duplicate-variation-title"
        const val JUDGMENT_DETECTOR = "detector-of-judgment-rule"
        const val DETERMINISTIC_BASELINE = "deterministic-variation-of-baseline-rule"
        const val UNKNOWN_TITLE = "unknown-variation-title"
    }
}

internal fun name(rule: CatalogRule): String =
    if (rule.variationOf == null) rule.id else "${rule.variationOf}, variation \"${rule.title}\""
