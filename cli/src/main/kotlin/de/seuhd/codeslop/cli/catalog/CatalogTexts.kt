package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.check.AvoidedWords
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml

internal class CatalogTexts(
    private val resources: Resources,
    private val catalog: Catalog,
    private val profiles: List<Profile>
) {
    fun citations(): List<Violation> {
        val shared = Config(Toml.parse(resources.list("rules")["references.toml"].orEmpty())).referenceIds()
        val ofRules =
            catalog.rules.flatMap { rule ->
                unknownReferences(rule.config, shared).map {
                    Violation("rules/${rule.catalog}.toml", null, "${rule.id}: names the unknown reference $it")
                }
            }
        val ofProfiles =
            profiles.flatMap { profile ->
                val known = shared + profile.config.referenceIds()
                (profile.config.tables("rule") + profile.config.tables("native")).flatMap { entry ->
                    unknownReferences(entry, known).map {
                        Violation("profiles/${profile.id}/profile.toml", null, "names the unknown reference $it")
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

    fun vocabulary(vocabulary: Vocabulary): List<Violation> {
        val groups =
            catalog.rules.map { it.catalog }.distinct().flatMap { name ->
                val source = Config(Toml.parse(resources.list("rules")["$name.toml"].orEmpty()))
                source.tables("group").flatMap { group ->
                    group.values
                        .filterKeys { it != "id" }
                        .flatMap { (field, value) -> texts(value).map { field to it } }
                        .flatMap { (field, text) ->
                            val place = if (field == "title") "" else "the $field of "
                            vocabulary.find(text).map {
                                Violation("rules/$name.toml", null, "${place}the group ${group.string("id")} names $it")
                            }
                        }
                }
            }
        return groups +
            catalog.rules.flatMap { rule ->
                rule.config.values
                    .filterKeys { it !in UNCHECKED_FIELDS }
                    .flatMap { (field, value) -> texts(value).map { field to it } }
                    .flatMap { (field, text) ->
                        vocabulary.find(text).map {
                            Violation("rules/${rule.catalog}.toml", null, "${rule.id}: the $field names $it")
                        }
                    }.distinct()
            }
    }

    fun avoided(words: AvoidedWords): List<Violation> =
        listOf("rules", "profiles").flatMap { directory ->
            resources
                .list(directory)
                .filterKeys { it.endsWith(".toml") && !(directory == "rules" && it == WORD_LISTS) }
                .flatMap { (name, text) ->
                    text.lines().withIndex().flatMap { (index, line) ->
                        words.find(line).map {
                            Violation(
                                "$directory/$name",
                                index + 1,
                                "uses \"${it.word}\", which the repository avoids. Use instead: ${it.instead}."
                            )
                        }
                    }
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
                "detector",
                "kinds",
                "patterns",
                "scope",
                "characters",
                "ranges",
                "trope",
                "abbreviations",
                "capitals",
                "done",
                "negations",
                "reasons",
                "reported"
            )
        private const val WORD_LISTS = "writing.toml"

        private val REFERENCE_ID = Regex("[a-z0-9][a-z0-9-]*")
    }
}
