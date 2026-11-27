package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.tests.Detector

/**
 * Finds, for each profile of the test catalog, the deterministic rules that neither a detector nor a reason covers. A
 * detector covers its own profile, all profiles for `*`, and every profile of its language when its profile applies to
 * every test file. The same holds for an entry of `[[not-applicable]]`. A profile that applies to every test file also
 * counts as covered when each other profile of its language covers the rule with a detector or an entry of its own. A
 * rule that names its check in `checked-by`, such as A2 of the diff check, needs no detector.
 */
internal class Coverage(
    private val rules: List<CatalogRule>,
    private val profiles: List<Profile>,
    private val detectors: List<Detector>
) {
    private val tests = profiles.filter { it.kind == Profile.TESTS }

    fun gaps(): List<Violation> {
        val deterministic =
            rules.filter {
                it.catalog == TESTS && it.detection == Detection.DETERMINISTIC && it.config.strings(CHECKED_BY) == null
            }
        return tests.sortedBy { it.id }.flatMap { profile ->
            deterministic.filter { !covered(profile, it.id) }.map {
                Violation(
                    "profiles/${profile.id}/profile.toml",
                    null,
                    "has no detector of ${it.id} and does not declare it not applicable"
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
            (shared + profile).any { own(it, rule) } || detectors.any { it.rule == rule && it.profile == ANY }
        val others = tests.filter { it.language == profile.language && it != profile }
        return inherited || (profile.everyFile && others.isNotEmpty() && others.all { own(it, rule) })
    }

    private fun own(
        profile: Profile,
        rule: String
    ): Boolean = rule in profile.notApplicable || detectors.any { it.rule == rule && it.profile == profile.id }

    private companion object {
        const val TESTS = "tests"
        const val ANY = Detector.ANY

        /** A rule with `checked-by`, such as A2 of the diff check, has no detector in the profiles. */
        const val CHECKED_BY = "checked-by"
    }
}
