package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.detectors.common.AssertedTexts
import java.nio.file.Path

/**
 * The keys of the configuration that remove findings: the entries of `[tests] exclude`, a rule that `enabled` turns
 * off, `exclude` narrows, or `min-words` raises, and the searches of `[tests.searches]`. Each needs a reason of at
 * least two words, so that the decision shows in a review. The [notes] name it in a full scan, and [violations] fail a
 * scan for a decision without its reason. They also fail a scan for a table `[tests.rules.<key>]` with a key outside
 * [rules], the keys of the test scanner, and for another problem of `[tests.searches]`. Each glob of `[tests] data`
 * among [unmatchedData] names no data file and fails a scan as well.
 */
class Decisions(
    root: Path,
    config: Config,
    rules: Set<String>,
    unmatchedData: List<String> = emptyList()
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
        unknown.forEach { violations += "$source: [tests.rules.$it] names no rule of the test scanner." }
        unmatchedData.forEach {
            violations += "$source: [tests] data lists \"$it\", which names no file of tab-separated values, " +
                "comma-separated values, or JSON."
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
        private val WORD = Regex("[A-Za-z]{2,}")
        private const val MIN_REASON_WORDS = 2
        private const val INCIDENTAL_PROSE = "compares-incidental-prose"
        private const val INCIDENTAL_PROSE_MIN_WORDS = 5

        /** The `min-words` of the rules that have the option, without a configuration. */
        val MIN_WORDS =
            mapOf(
                AssertedTexts.PRODUCTION_TEXT to AssertedTexts.PRODUCTION_TEXT_MIN_WORDS,
                INCIDENTAL_PROSE to INCIDENTAL_PROSE_MIN_WORDS
            )

        /** Whether [reason] has at least two words, as the reason of a decision needs. */
        fun reasoned(reason: String): Boolean = WORD.findAll(reason).count() >= MIN_REASON_WORDS
    }
}
