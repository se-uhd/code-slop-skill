package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.hook.SessionText
import de.seuhd.codeslop.cli.writing.Passage
import de.seuhd.codeslop.cli.writing.TextKind
import de.seuhd.codeslop.cli.writing.Writing
import de.seuhd.codeslop.cli.writing.WritingContext
import de.seuhd.codeslop.cli.writing.WritingDetector
import de.seuhd.codeslop.cli.writing.WritingRule

// ADR-015 the format of the keys, the groups, the blocking lists of the hooks, and no names in the old rule ID format
internal class Keys(
    private val resources: Resources,
    private val catalog: Catalog,
    private val writingDetectors: List<WritingDetector>
) {
    private val writingRules = WritingRule.of(catalog)

    fun violations(documents: Map<String, String>): List<Violation> =
        buildList {
            addAll(forms())
            addAll(duplicates())
            addAll(words())
            addAll(phrases())
            addAll(groups())
            addAll(blocking())
            addAll(oldIds(documents))
        }

    private fun forms(): List<Violation> =
        catalog.rules.filterNot { RULE.matches(it.id) }.map {
            Violation(path(it.catalog), null, "${it.id}: a rule key has 2 to 5 lowercase words joined by hyphens")
        } +
            catalog.groups.mapNotNull { group ->
                val message =
                    when {
                        !GROUP.matches(group.id) -> {
                            "a group key has 1 to 5 lowercase words joined by hyphens"
                        }

                        '-' !in group.id && group.title.trim().contains(' ') -> {
                            "a group key of one word needs a title of one word"
                        }

                        else -> {
                            null
                        }
                    }
                message?.let { Violation(path(group.catalog), null, "the group ${group.id}: $it") }
            }

    private fun duplicates(): List<Violation> {
        val references =
            Config(Toml.parse(resources.read("rules/references.toml"))).tables("reference").mapNotNull {
                it.string("id")
            }
        val rules = catalog.rules.map { it.id }
        val groups = catalog.groups.map { it.id }
        return (groups.groupBy { it }.filterValues { it.size > 1 }.keys + groups.filter { it in rules }).map {
            Violation("rules/", null, "the key $it names more than one rule or group")
        } +
            (rules + groups).filter { it in references }.distinct().map {
                Violation("rules/", null, "the key $it is also the ID of a reference in rules/references.toml")
            }
    }

    private fun words(): List<Violation> {
        val abbreviations = writingRules.flatMap { it.abbreviations }.map { it.lowercase() }.toSet()
        return keysWithPaths().flatMap { (path, key) ->
            key.split('-').mapNotNull { word ->
                when (word) {
                    in NUMBERS -> Violation(path, null, "$key: the word $word of the key is a number")
                    in abbreviations -> Violation(path, null, "$key: the word $word of the key is an abbreviation")
                    else -> null
                }
            }
        }
    }

    private fun phrases(): List<Violation> {
        val rules = writingRules.filter { it.detection == Detection.DETERMINISTIC && TextKind.DOC in it.kinds }
        val writing = Writing(rules, WritingContext(conventions = rules.map { it.id }.toSet()), writingDetectors)
        val keys = keysWithPaths()
        val passages =
            keys.mapIndexed { index, (path, key) -> Passage(TextKind.DOC, path, index + 1, listOf(words(key))) }
        return writing.findings(passages, setOf(Detection.DETERMINISTIC, Detection.HEURISTIC)).map {
            val key = keys[it.line - 1].second
            Violation(it.path, null, "$key: the words of the key give a finding of ${it.rule}: ${it.message}")
        }
    }

    private fun groups(): List<Violation> =
        catalog.rules.groupBy { it.catalog }.flatMap { (name, rules) ->
            val groups =
                catalog.groups
                    .filter { it.catalog == name }
                    .map { it.id }
                    .toSet()
            val path = path(name)
            if (groups.isEmpty()) {
                rules.filter { it.group != null }.map {
                    Violation(path, null, "${it.id}: names the group ${it.group} in a catalog without groups")
                }
            } else {
                rules.filter { it.group !in groups }.map {
                    Violation(path, null, "${it.id}: does not name a group of the catalog in the field group")
                } +
                    (groups - rules.mapNotNull { it.group }.toSet()).map {
                        Violation(path, null, "the group $it has no rule")
                    }
            }
        }

    private fun blocking(): List<Violation> {
        val table = Config(Toml.parse(resources.read(TEXTS)))
        val rules = writingRules.map { it.id }.toSet()
        return SessionText.entries.flatMap { kind ->
            table.strings("${kind.key}.blocking").orEmpty().filter { it !in rules }.map {
                Violation(TEXTS, null, "[${kind.key}] blocking names $it, which is not a writing rule")
            }
        }
    }

    private fun oldIds(documents: Map<String, String>): List<Violation> {
        val files =
            DIRECTORIES.flatMap { directory ->
                resources.list(directory).filterKeys { !it.startsWith(AI_SLOP) }.map { (name, text) ->
                    "$directory/$name" to text
                }
            } + documents.toList()
        return files.flatMap { (path, text) ->
            text.lines().withIndex().flatMap { (index, line) ->
                OLD_ID.findAll(line).map {
                    Violation(path, index + 1, "names ${it.value} in the form of an old rule ID. Name the rule by key.")
                }
            }
        }
    }

    private fun keysWithPaths(): List<Pair<String, String>> =
        catalog.rules.map { path(it.catalog) to it.id } + catalog.groups.map { path(it.catalog) to it.id }

    private fun path(catalog: String): String = "rules/$catalog.toml"

    private fun words(key: String): String = key.replace('-', ' ')

    private companion object {
        private const val TEXTS = "hooks/texts.toml"
        private const val AI_SLOP = "ai-slop/"
        private val DIRECTORIES = listOf("rules", "profiles", "hooks", "skills")
        private val RULE = Regex("[a-z]+(?:-[a-z]+){1,4}")
        private val GROUP = Regex("[a-z]+(?:-[a-z]+){0,4}")

        // ADR-015 only the group letters of the old IDs, so that a word such as H1 does not match
        private val OLD_ID =
            Regex("""(?<![A-Za-z0-9_])(?:T|N|I|F|D|A|G|P|R[CSRMADF]|CM|CO|MD|M|W)\d{1,2}[a-d]?(?![A-Za-z0-9_])""")

        // ADR-015 not one, which also means a single thing, as in one-point-per-long-sentence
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
