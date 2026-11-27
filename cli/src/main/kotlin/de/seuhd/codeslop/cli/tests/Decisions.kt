package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import java.nio.file.Path

/**
 * The rules that the configuration turns off with `enabled = false` or narrows with `exclude`. Each of these rules
 * needs a `reason` of at least two words, so that the decision shows in a review: The [notes] name it in a full scan,
 * and [violations] fail a scan for a decision without its reason.
 */
class Decisions(
    root: Path,
    config: Config
) {
    private val source = config.source?.let { root.relativize(it).toString() } ?: Config.FILE_NAMES.first()

    val notes = mutableListOf<String>()
    val violations = mutableListOf<String>()

    init {
        val rules = config.table("tests.rules")
        for (id in rules.values.keys.sorted()) {
            val rule = rules.table(id)
            val excluded = rule.strings("exclude").orEmpty()
            val decision =
                when {
                    rule.bool("enabled") == false -> "turns off $id"
                    excluded.isNotEmpty() -> "excludes ${excluded.joinToString(", ")} from $id"
                    else -> null
                }
            val reason = rule.string("reason")?.trim().orEmpty()
            if (decision != null && WORD.findAll(reason).count() < MIN_WORDS) {
                violations += "$source: [tests.rules.$id] $decision without a reason. Add reason = \"...\"."
            } else if (decision != null) {
                notes += "$source $decision: $reason"
            }
        }
    }

    private companion object {
        private val WORD = Regex("[A-Za-z]{2,}")
        const val MIN_WORDS = 2
    }
}
