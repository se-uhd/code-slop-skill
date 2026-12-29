package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.catalog.RuleSwitches
import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.check.Reasons
import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.ConfigKeys
import de.seuhd.codeslop.cli.tests.detectors.common.AssertedTexts

/**
 * The configuration keys that remove findings: the entries of `[tests] exclude`, a rule that `[rules]` turns off, an
 * `exclude` of `[rules.<id>]` that narrows a rule, a `min-words` that raises its minimum, the queries in
 * `[tests.queries]`, and the exempt tags in `[tests.go]`. Each of them needs a reason. A full scan prints the reasons
 * and the globs of [unmatched] in the [notes]. The [issues] fail a scan for a missing reason, for a key that no reader
 * takes ([ConfigKeys]), for a problem in `[tests.queries]`, and for [unmatchedData].
 */
class Decisions(
    config: Config,
    rules: Set<String>,
    unmatchedData: List<String> = emptyList(),
    unmatched: List<Pair<String, String>> = emptyList()
) {
    private val source = config.name ?: Config.FILE_NAMES.first()

    /** The rows of the decisions with their reasons. */
    val notes = mutableListOf<String>()
    val issues = mutableListOf<Issue>()

    init {
        for ([excluded, reason] in TestFiles.exclusions(config)) {
            val path = excluded.ifEmpty { "<glob>" }
            if (reason == null) {
                val message =
                    "[tests] exclude lists \"$path\", which needs the form { path = \"$path\", reason = \"...\" } " +
                        "with a reason."
                issues += Issue(source, null, message, kind = EXCLUSION_WITHOUT_REASON)
            } else if (TestFiles.EXCLUDE to excluded !in unmatched) {
                notes += row(EXCLUSION, "excludes $excluded from the scan: $reason", source)
            }
        }
        unmatched.forEach { [key, glob] ->
            val message = "[tests] $key lists \"$glob\", which does not match a test file or a support file."
            notes += row(GLOB_WITHOUT_MATCH, message, source)
        }
        val switches = RuleSwitches(config)
        issues +=
            TABLES.flatMap { ConfigKeys.problems(config.values, source, it) }.map {
                Issue(source, null, it.removePrefix("$source: "), kind = UNKNOWN_SETTING)
            }
        issues += switches.problems(source)
        notes += switches.notes(source)
        unmatchedData.forEach {
            val message = "[tests] data lists \"$it\", which does not match a TSV, CSV, or JSON file."
            issues += Issue(source, null, message, kind = DATA_GLOB_WITHOUT_MATCH)
        }
        issues += QuerySettings.problems(config).map { it.copy(path = source) }
        QuerySettings.decision(config)?.let { [decision, reason] ->
            notes += row(QUERY_SETTING, "$decision: $reason", source)
        }
        buildTags(config)
        for (id in switches.rules.filter { it in rules }.sorted()) {
            val rule = switches.options(id)
            val decision = decisions(id, rule).joinToString(" and ").ifEmpty { null } ?: continue
            val reason = rule.string("reason")?.trim().orEmpty()
            if (Reasons.given(reason)) {
                notes += row(RULE_SETTING, "$decision: $reason", source)
            } else {
                val message = "[rules.$id] $decision without a reason. Add reason = \"...\"."
                issues += Issue(source, null, message, kind = WITHOUT_REASON)
            }
        }
    }

    private fun buildTags(config: Config) {
        val tags = config.strings(ConfigKeys.BUILD_TAGS).orEmpty()
        val decision = "[tests.go] exempts the Go test files with the build tags ${tags.joinToString(", ")}"
        val reason = config.string(TAGS_REASON)?.trim().orEmpty()
        if (tags.isNotEmpty() && Reasons.given(reason)) {
            notes += row(BUILD_TAG_SETTING, "$decision: $reason", source)
        } else if (tags.isNotEmpty()) {
            issues += Issue(source, null, "$decision without a reason. Add reason = \"...\".", kind = WITHOUT_REASON)
        }
    }

    private fun decisions(
        id: String,
        rule: Config
    ): List<String> {
        val excluded = rule.strings("exclude").orEmpty()
        val words = rule.int("min-words")?.takeIf { words -> MIN_WORDS[id]?.let { words > it } == true }
        return listOfNotNull(
            "excludes ${excluded.joinToString(", ")} from $id".takeIf { excluded.isNotEmpty() },
            words?.let { "raises min-words of $id to $it" }
        )
    }

    companion object {
        // ADR-025 the tables that scan-tests reads, which the configuration of a commit holds as it is
        private val TABLES = listOf("tests", RuleSwitches.RULES, "suppressions")

        /** The kind of the row of a setting that removes findings and has no reason. */
        const val WITHOUT_REASON = "setting-without-reason"
        private const val EXCLUSION_WITHOUT_REASON = "exclusion-without-reason"
        private const val EXCLUSION = "exclusion"
        private const val UNKNOWN_SETTING = "unknown-setting"
        private const val GLOB_WITHOUT_MATCH = "glob-without-match"
        private const val DATA_GLOB_WITHOUT_MATCH = "data-glob-without-match"
        private const val QUERY_SETTING = "query-setting"
        private const val BUILD_TAG_SETTING = "build-tag-setting"
        private const val TAGS_REASON = "tests.go.reason"
        private const val RULE_SETTING = "rule-setting"

        /**
         * The default `min-words` of each rule ID that has the option: the smaller of the defaults of its variations,
         * so that a value above it raises the minimum of each variation.
         */
        val MIN_WORDS = mapOf(AssertedTexts.PRODUCTION_TEXT to AssertedTexts.PRODUCTION_TEXT_MIN_WORDS)
    }
}
