package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.tests.Detector

internal class Coverage(
    private val rules: List<CatalogRule>,
    profiles: List<Profile>,
    private val detectors: List<Detector>
) {
    private val tests = profiles.filter { it.kind == Profile.TESTS }

    // ADR-004 a profile covers a rule that `diff` checks through the syntax in its table [diff]
    private val diff = rules.filter { DIFF in it.config.strings(CHECKED_BY).orEmpty() }.map { it.id }.toSet()

    fun gaps(): List<Violation> {
        val deterministic = rules.filter { it.catalog == TESTS && it.detection == Detection.DETERMINISTIC }
        return tests.sortedBy { it.id }.flatMap { profile ->
            deterministic.filter { !covered(profile, it.id) }.map {
                val missing = if (it.id in diff) "does not name assertions or skips in [diff]" else "has no detector"
                Violation(
                    "profiles/${profile.id}/profile.toml",
                    null,
                    "$missing of ${it.id} and does not declare it not applicable"
                )
            }
        }
    }

    private fun covered(
        profile: Profile,
        rule: String
    ): Boolean {
        val shared = tests.filter { it.language == profile.language && it.everyFile }
        val inherited =
            (shared + profile).any { coversItself(it, rule) } || detectors.any { it.rule == rule && it.profile == ANY }
        val others = tests.filter { it.language == profile.language && it != profile }
        return inherited || (profile.everyFile && others.isNotEmpty() && others.all { coversItself(it, rule) })
    }

    private fun coversItself(
        profile: Profile,
        rule: String
    ): Boolean =
        rule in profile.notApplicable || detectors.any { it.rule == rule && it.profile == profile.id } ||
            (rule in diff && profile.diff.declared)

    private companion object {
        const val TESTS = "tests"
        const val ANY = Detector.ANY

        const val CHECKED_BY = "checked-by"
        const val DIFF = "diff"
    }
}
