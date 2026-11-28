package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.detectors.common.AssertedTexts
import java.nio.file.Path

/**
 * The keys of the configuration that remove findings: the entries of `[tests] exclude`, and a rule that `enabled` turns
 * off, `exclude` narrows, `prefixes` of T2b narrows, or `min-words` raises. Each needs a reason of at least two words,
 * so that the decision shows in a review. The [notes] name it in a full scan, and [violations] fail a scan for a
 * decision without its reason.
 */
class Decisions(
    root: Path,
    config: Config
) {
    private val source = config.source?.let { root.relativize(it).toString() } ?: Config.FILE_NAMES.first()

    val notes = mutableListOf<String>()
    val violations = mutableListOf<String>()

    init {
        for (exclusion in TestFiles.exclusions(config)) {
            val path = exclusion.path.ifEmpty { "<glob>" }
            if (exclusion.reason == null) {
                violations += "$source: [tests] exclude lists \"$path\", which needs the form " +
                    "{ path = \"$path\", reason = \"...\" } with a reason of at least two words."
            } else {
                notes += "$source excludes ${exclusion.path} from the scan: ${exclusion.reason}"
            }
        }
        val rules = config.table("tests.rules")
        for (id in rules.values.keys.sorted()) {
            val rule = rules.table(id)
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
        val prefixes = rule.strings("prefixes")
        val dropped = if (id == T2B && prefixes != null) PREFIXES - prefixes.toSet() else emptyList()
        val words = rule.int("min-words")?.takeIf { words -> MIN_WORDS[id]?.let { words > it } == true }
        return listOfNotNull(
            "turns off $id".takeIf { rule.bool("enabled") == false },
            "excludes ${excluded.joinToString(", ")} from $id".takeIf { excluded.isNotEmpty() },
            "drops the prefixes ${dropped.joinToString(", ")} of $id".takeIf { dropped.isNotEmpty() },
            words?.let { "raises min-words of $id to $it" }
        )
    }

    companion object {
        private val WORD = Regex("[A-Za-z]{2,}")
        private const val MIN_REASON_WORDS = 2
        private const val T2B = "T2b"
        private const val I1B_MIN_WORDS = 5

        /** The prefixes of the constants that T2b finds without `prefixes`. */
        val PREFIXES = listOf("MAX_", "MIN_")

        /** The `min-words` of the rules that have the option, without a configuration. */
        val MIN_WORDS = mapOf(AssertedTexts.I1 to AssertedTexts.I1_MIN_WORDS, "I1b" to I1B_MIN_WORDS)

        /** Whether [reason] has at least two words, as the reason of a decision needs. */
        fun reasoned(reason: String): Boolean = WORD.findAll(reason).count() >= MIN_REASON_WORDS
    }
}
