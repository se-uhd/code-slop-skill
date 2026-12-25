package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.tests.Detector

internal class Coverage(
    private val catalog: Catalog,
    profiles: List<Profile>,
    private val detectors: List<Detector>
) {
    private val tests = profiles.filter { it.kind == Profile.TESTS }

    fun gaps(): List<Issue> {
        val deterministic =
            catalog.all.filter { it.detection == Detection.DETERMINISTIC && (it.catalog == TESTS || diff(it)) }
        return tests.sortedBy { it.id }.flatMap { profile ->
            deterministic.filter { !covered(profile, it) }.map {
                val missing = if (diff(it)) "does not name assertions or skips in [diff]" else "has no detector"
                Issue(
                    "profiles/${profile.id}/profile.toml",
                    null,
                    "$missing of ${name(it)} and does not declare it not applicable",
                    kind = "deterministic-variation-without-entry"
                )
            }
        }
    }

    private fun name(rule: CatalogRule): String =
        if (catalog.variationsOf(rule.id).size > 1) "${rule.id} (${rule.title})" else rule.id

    // ADR-004 a profile covers a rule that `diff` checks through the syntax in its table [diff], in any rule set
    private fun diff(rule: CatalogRule): Boolean = DIFF in rule.config.strings(CHECKED_BY).orEmpty()

    private fun covered(
        profile: Profile,
        rule: CatalogRule
    ): Boolean {
        val shared = tests.filter { it.language == profile.language && it.everyFile }
        val everywhere =
            detectors.any { it.rule == rule.id && it.profile == ANY } && tests.any { shown(it, rule) }
        val inherited = (shared + profile).any { coversItself(it, rule) } || everywhere
        val others = tests.filter { it.language == profile.language && it != profile }
        return inherited || (profile.everyFile && others.isNotEmpty() && others.all { coversItself(it, rule) })
    }

    private fun coversItself(
        profile: Profile,
        rule: CatalogRule
    ): Boolean {
        val rules = catalog.reporting(rule.id)
        val detected = shown(profile, rule) && detectors.any { it.rule == rule.id && it.profile == profile.id }
        val decided =
            profile.config.tables("native").any { native ->
                rule.id in native.strings("covers").orEmpty() &&
                    (
                        rule.title in
                            native
                                .strings(
                                    "variations"
                                ).orEmpty() || rules.count { it.variationOf != null } <= 1
                    )
            }
        return profile.notApplicable.any { it.names(rule, rules) } || detected || decided ||
            (diff(rule) && profile.diff.declared)
    }

    private fun shown(
        profile: Profile,
        rule: CatalogRule
    ): Boolean = profile.entries.any { it.names(rule, catalog.reporting(rule.id)) }

    private companion object {
        const val TESTS = "tests"
        const val ANY = Detector.ANY

        const val CHECKED_BY = "checked-by"
        const val DIFF = "diff"
    }
}
