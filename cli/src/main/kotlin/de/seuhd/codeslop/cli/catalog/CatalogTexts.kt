package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml

internal class CatalogTexts(
    private val resources: Resources,
    private val catalog: Catalog,
    private val profiles: List<Profile>
) {
    fun citations(): List<Issue> {
        val shared = Config(Toml.parse(resources.list("rules")["references.toml"].orEmpty())).referenceIds()
        val ofRules =
            catalog.all.flatMap { rule ->
                unknownReferences(rule.config, shared).map {
                    Issue(
                        "rules/${rule.catalog}.toml",
                        null,
                        "${rule.id}: names the unknown reference $it",
                        kind = UNKNOWN
                    )
                }
            }
        val ofProfiles =
            profiles.flatMap { profile ->
                val known = shared + profile.config.referenceIds()
                (profile.config.tables("rule") + profile.config.tables("native")).flatMap { entry ->
                    unknownReferences(entry, known).map {
                        Issue(
                            "profiles/${profile.id}/profile.toml",
                            null,
                            "names the unknown reference $it",
                            kind = UNKNOWN
                        )
                    }
                }
            }
        return ofRules + ofProfiles
    }

    private fun Config.referenceIds(): Set<String> = tables("reference").mapNotNull { it.string("id") }.toSet()

    private fun unknownReferences(
        entry: Config,
        known: Set<String>
    ): List<String> = entry.strings("references").orEmpty().filter { REFERENCE_ID.matches(it) && it !in known }

    fun vocabulary(vocabulary: Vocabulary): List<Issue> {
        val categories =
            catalog.rules.map { it.catalog }.distinct().flatMap { name ->
                val source = Config(Toml.parse(resources.list("rules")["$name.toml"].orEmpty()))
                source.tables("category").flatMap { category ->
                    category.values
                        .filterKeys { it != "id" }
                        .flatMap { [field, value] -> texts(value).map { field to it } }
                        .flatMap { [field, text] ->
                            val place = if (field == "title") "" else "the $field of "
                            vocabulary.find(text).map {
                                Issue(
                                    "rules/$name.toml",
                                    null,
                                    "$place$RULE_CATEGORY ${category.string("id")} names $it",
                                    kind = NAME
                                )
                            }
                        }
                }
            }
        return categories +
            catalog.all.flatMap { rule ->
                rule.config.values
                    .filterKeys { it !in UNCHECKED_FIELDS }
                    .flatMap { [field, value] -> texts(value).map { field to it } }
                    .flatMap { [field, text] ->
                        vocabulary.find(text).map {
                            Issue("rules/${rule.catalog}.toml", null, "${rule.id}: the $field names $it", kind = NAME)
                        }
                    }.distinct()
            }
    }

    private fun texts(value: Any?): List<String> =
        when (value) {
            is String -> listOf(value)
            is List<*> -> value.flatMap(::texts)
            else -> emptyList()
        }

    private companion object {
        private val UNCHECKED_FIELDS =
            setOf(
                "id",
                "detection",
                "references",
                "baseline",
                "checked-by",
                "scope"
            )

        private val REFERENCE_ID = Regex("[a-z0-9][a-z0-9-]*")
        const val UNKNOWN = "unknown-reference"
        const val NAME = "name-of-a-language-or-tool"
    }
}
