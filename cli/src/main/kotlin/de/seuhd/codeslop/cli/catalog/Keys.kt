package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml

// ADR-018 the format of rule IDs; ADR-019 the rule categories
internal class Keys(
    private val resources: Resources,
    private val catalog: Catalog
) {
    fun issues(): List<Issue> =
        buildList {
            addAll(forms())
            addAll(duplicates())
            addAll(numbers())
            addAll(categories())
        }

    private fun forms(): List<Issue> =
        catalog.all.filter { it.variationOf == null || it.ownId }.filterNot { RULE.matches(it.id) }.map {
            Issue(path(it.catalog), null, "${it.id}: a rule ID has lowercase words joined by hyphens", kind = MALFORMED)
        } +
            catalog.categories.mapNotNull { category ->
                val message =
                    when {
                        !RULE.matches(category.id) -> {
                            "a rule ID has lowercase words joined by hyphens"
                        }

                        '-' !in category.id && category.title.trim().contains(' ') -> {
                            "a rule ID of one word needs a title of one word"
                        }

                        else -> {
                            null
                        }
                    }
                message?.let {
                    Issue(path(category.catalog), null, "$RULE_CATEGORY ${category.id}: $it", kind = MALFORMED)
                }
            }

    private fun duplicates(): List<Issue> {
        val references =
            Config(Toml.parse(resources.read("rules/references.toml"))).tables("reference").mapNotNull {
                it.string("id")
            }
        val rules = catalog.ids.toList()
        val categories = catalog.categories.map { it.id }
        val shared =
            catalog.variations.filter { it.ownId }.groupBy { it.id }.filterValues { variations ->
                variations.map { it.variationOf }.distinct().size > 1 || catalog[variations.first().id] != null
            }
        return (
            categories.groupBy { it }.filterValues { it.size > 1 }.keys + categories.filter { it in rules } +
                shared.keys
        ).map { Issue("rules/", null, "the ID $it names more than one rule or rule category", kind = DUPLICATE) } +
            (rules + categories).filter { it in references }.distinct().map {
                Issue(
                    "rules/",
                    null,
                    "the ID $it is also the ID of a reference in rules/references.toml",
                    kind = REFERENCE_ID
                )
            }
    }

    private fun numbers(): List<Issue> =
        keysWithPaths().flatMap { (path, key) ->
            key.split('-').filter { it in NUMBERS }.map {
                Issue(path, null, "$key: the word $it of the key is a number", kind = MALFORMED)
            }
        }

    private fun categories(): List<Issue> =
        catalog.rules.groupBy { it.catalog }.flatMap { (name, rules) ->
            val categories =
                catalog.categories
                    .filter { it.catalog == name }
                    .map { it.id }
                    .toSet()
            val path = path(name)
            val all = catalog.all.filter { it.catalog == name }
            if (categories.isEmpty()) {
                all.filter { it.category != null }.map {
                    Issue(
                        path,
                        null,
                        "${it.id}: names the rule category ${it.category} in a catalog without rule categories",
                        kind = INVALID_CATEGORY
                    )
                }
            } else {
                all.filter { it.category !in categories }.map {
                    Issue(
                        path,
                        null,
                        "${it.id}: the field category holds no ID of a rule category of the catalog",
                        kind = INVALID_CATEGORY
                    )
                } +
                    (categories - all.mapNotNull { it.category }.toSet()).map {
                        Issue(path, null, "$RULE_CATEGORY $it has no rule", kind = INVALID_CATEGORY)
                    }
            }
        }

    private fun keysWithPaths(): List<Pair<String, String>> =
        catalog.all
            .map { path(it.catalog) to it.id }
            .distinct() +
            catalog.categories.map { path(it.catalog) to it.id }

    private fun path(catalog: String): String = "rules/$catalog.toml"

    private companion object {
        private val RULE = Regex("[a-z]+(?:-[a-z]+)*")
        const val MALFORMED = "malformed-rule-id"
        const val DUPLICATE = "duplicate-rule-id"
        const val REFERENCE_ID = "rule-id-that-is-a-reference-id"
        const val INVALID_CATEGORY = "invalid-rule-category"

        // ADR-018 not one, which also means a single thing
        private val NUMBERS =
            setOf(
                "zero",
                "two",
                "three",
                "four",
                "five",
                "six",
                "seven",
                "eight",
                "nine",
                "ten",
                "eleven",
                "twelve",
                "hundred",
                "thousand"
            )
    }
}
