package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.detectors.common.AssertedTexts
import java.nio.file.Path

/**
 * The configuration keys that remove findings: the entries of `[tests] exclude`, a rule that `enabled` turns off,
 * `exclude` narrows, or `min-words` raises, and the searches in `[tests.searches]`. Each of these decisions needs a
 * reason of at least two words, which a full scan prints in the [notes]. The [violations] fail a scan for a decision
 * without a reason and for an unknown key in `[tests]`, `[tests.rules]`, or `[tests] conventions`. They also fail it
 * for a convention that only `enabled` turns on, a problem in `[tests.searches]`, and a glob of [unmatchedData].
 */
class Decisions(
    root: Path,
    config: Config,
    rules: Set<String>,
    unmatchedData: List<String> = emptyList(),
    conventions: Set<String> = emptySet()
) {
    private val source = config.source?.let { root.relativize(it).toString() } ?: Config.FILE_NAMES.first()

    val notes = mutableListOf<String>()
    val violations = mutableListOf<String>()

    init {
        for ((excluded, reason) in TestFiles.exclusions(config)) {
            val path = excluded.ifEmpty { "<glob>" }
            if (reason == null) {
                violations += "$source: [tests] exclude lists \"$path\", which needs the form " +
                    "{ path = \"$path\", reason = \"...\" } with a reason of at least two words."
            } else {
                notes += "$source excludes $excluded from the scan: $reason"
            }
        }
        val table = config.table("tests.rules")
        val (known, unknown) =
            table.values.keys
                .sorted()
                .partition { it in rules }
        unknown.forEach { violations += "$source: [tests.rules.$it] does not name a rule of the test scanner." }
        violations += settings(config, conventions)
        unmatchedData.forEach {
            violations += "$source: [tests] data lists \"$it\", which does not match a TSV, CSV, or JSON file."
        }
        SearchSettings.problems(config).forEach { violations += "$source: $it" }
        SearchSettings.decision(config)?.let { (decision, reason) -> notes += "$source $decision: $reason" }
        for (id in known) {
            val rule = table.table(id)
            val decision = decisions(id, rule).joinToString(" and ").ifEmpty { null } ?: continue
            val reason = rule.string("reason")?.trim().orEmpty()
            if (reasoned(reason)) {
                notes += "$source $decision: $reason"
            } else {
                violations += "$source: [tests.rules.$id] $decision without a reason. Add reason = \"...\"."
            }
        }
    }

    private fun settings(
        config: Config,
        conventions: Set<String>
    ): List<String> {
        val named = config.strings(CONVENTIONS).orEmpty()
        val keys = (config.table("tests").values.keys - KEYS).sorted()
        val enabled = conventions.filter { config.table("tests.rules.$it").bool("enabled") == true && it !in named }
        return buildList {
            keys.mapTo(this) { "$source: [tests] has no setting $it, only ${KEYS.joinToString(", ")}." }
            named.filter { it !in conventions }.mapTo(this) {
                "$source: [tests] conventions lists $it, which is not a convention rule of the test scanner."
            }
            enabled.mapTo(this) {
                "$source: [tests.rules.$it] enabled = true does not turn on a convention. " +
                    "List it in [tests] conventions."
            }
        }
    }

    private fun decisions(
        id: String,
        rule: Config
    ): List<String> {
        val excluded = rule.strings("exclude").orEmpty()
        val words = rule.int("min-words")?.takeIf { words -> MIN_WORDS[id]?.let { words > it } == true }
        return listOfNotNull(
            "turns off $id".takeIf { rule.bool("enabled") == false },
            "excludes ${excluded.joinToString(", ")} from $id".takeIf { excluded.isNotEmpty() },
            words?.let { "raises min-words of $id to $it" }
        )
    }

    companion object {
        /** The key of the convention rules that the repository follows, such as `controller-test-mocks-services`. */
        const val CONVENTIONS = "tests.conventions"

        private val WORD = Regex("[A-Za-z]{2,}")
        private const val MIN_REASON_WORDS = 2
        private const val INCIDENTAL_PROSE = "compares-incidental-prose"
        private const val INCIDENTAL_PROSE_MIN_WORDS = 5
        private val KEYS =
            listOf("include", "exclude", "data", "baseline", "heuristics", "conventions", "rules", "searches", "bats")

        /** The default `min-words` of each rule that has the option. */
        val MIN_WORDS =
            mapOf(
                AssertedTexts.PRODUCTION_TEXT to AssertedTexts.PRODUCTION_TEXT_MIN_WORDS,
                INCIDENTAL_PROSE to INCIDENTAL_PROSE_MIN_WORDS
            )

        /** Whether [reason] has at least two words, the minimum for the reason of a decision. */
        fun reasoned(reason: String): Boolean = WORD.findAll(reason).count() >= MIN_REASON_WORDS
    }
}
