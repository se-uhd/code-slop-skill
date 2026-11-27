package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.check.AvoidedWords
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.mutation.MutationAdapter
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.writing.WritingDetector
import de.seuhd.codeslop.cli.writing.WritingDetectors
import de.seuhd.codeslop.cli.writing.WritingRule

/**
 * Checks that the layers stay apart. Every detector, profile entry, reference, and adapter names something that
 * exists, and every rule has a known detection class. Every deterministic rule is detected or declared not applicable
 * in each profile, and no general rule names a language, a framework, or a tool. No catalog or profile uses one of the
 * [words] that the repository avoids, and the generated documents are current. `docs/design.md` describes the check.
 */
class CatalogCheck(
    private val resources: Resources,
    private val detectors: List<Detector>,
    private val mutationAdapters: List<MutationAdapter>,
    private val languages: List<LanguageAdapter>,
    private val implementations: Implementations = Implementations(null),
    private val words: AvoidedWords = AvoidedWords(emptyMap()),
    private val writingDetectors: List<WritingDetector> = WritingDetectors.all
) {
    private val catalog = Catalog.load(resources)
    private val profiles = Profile.load(resources)
    private val ids = catalog.rules.map { it.id }.toSet()
    private val texts = CatalogTexts(resources, catalog, profiles)

    /** Checks the layers, and compares [documents], the files of `docs/catalog/` by path, with the rendered ones. */
    fun check(documents: Map<String, String>): CheckResult =
        CheckResult(
            violations =
                references() + detection() + checkedBy() + profileEntries() + texts.citations() +
                    Coverage(catalog.rules, profiles, detectors).gaps() + examples() + mutation() +
                    texts.vocabulary(Vocabulary(names())) + texts.avoided(words) + writing() + documents(documents)
        )

    private fun references(): List<Violation> =
        detectors.flatMap { detector ->
            val name = detector.javaClass.name
            listOfNotNull(
                Violation(name, null, "names the unknown rule ${detector.rule}").takeIf { detector.rule !in ids },
                Violation(name, null, "names the unknown profile ${detector.profile}").takeIf {
                    detector.profile != Detector.ANY && profiles.none { it.id == detector.profile }
                }
            )
        } +
            catalog.rules.groupBy { it.id }.filterValues { it.size > 1 }.keys.map {
                Violation("rules/", null, "defines the rule $it more than once")
            }

    private fun detection(): List<Violation> =
        catalog.rules.mapNotNull { rule ->
            val path = "rules/${rule.catalog}.toml"
            when {
                rule.detection == null -> {
                    val value = rule.config.string("detection").orEmpty()
                    Violation(path, null, "${rule.id}: the detection class '$value' is none of $CLASSES")
                }

                rule.detection == Detection.JUDGMENT && detectors.any { it.rule == rule.id } -> {
                    Violation(path, null, "${rule.id}: a judgment rule has a detector")
                }

                else -> {
                    null
                }
            }
        }

    /** Each deterministic rule outside the test catalog names what checks it, and each name exists. */
    private fun checkedBy(): List<Violation> =
        catalog.rules
            .filter { rule ->
                rule.detection == Detection.DETERMINISTIC &&
                    (rule.catalog != TESTS || rule.config.strings("checked-by") != null)
            }.flatMap { rule ->
                val path = "rules/${rule.catalog}.toml"
                val entries = rule.config.strings("checked-by").orEmpty()
                if (entries.isEmpty()) {
                    listOf(Violation(path, null, "${rule.id}: a deterministic rule names what checks it in checked-by"))
                } else {
                    entries.filterNot(implementations::exists).map {
                        Violation(path, null, "${rule.id}: checked-by names $it, which does not exist")
                    }
                }
            }

    private fun profileEntries(): List<Violation> =
        profiles.flatMap { profile ->
            val path = "profiles/${profile.id}/profile.toml"
            val covered = profile.config.tables("native").flatMap { it.strings("covers").orEmpty() }
            val unknown = (profile.entries + profile.notApplicable + covered).filter { it !in ids }
            val language = profile.language.takeIf { id -> languages.none { it.id == id } }
            unknown.map { Violation(path, null, "names the unknown rule $it") } +
                listOfNotNull(language?.let { Violation(path, null, "names the language $it, which has no adapter") })
        }

    /** Each detector has a bad and a good example in its profile, and a detector of `*` in at least one profile. */
    private fun examples(): List<Violation> =
        detectors
            .flatMap { detector ->
                if (detector.profile == Detector.ANY) {
                    listOf(
                        Violation("profiles/", null, "has no bad and good example of ${detector.rule}").takeIf {
                            profiles.none { complete(it, detector.rule) }
                        }
                    )
                } else {
                    profiles.filter { it.id == detector.profile && !complete(it, detector.rule) }.map {
                        val path = "profiles/${it.id}/profile.toml"
                        Violation(path, null, "has no bad and good example of ${detector.rule}")
                    }
                }
            }.filterNotNull()
            .distinct()

    private fun complete(
        profile: Profile,
        rule: String
    ): Boolean =
        profile.config.tables("rule").any {
            it.string("id") == rule && it.string("bad") != null && it.string("good") != null
        }

    /**
     * Each rule of the writing catalog names known kinds of text and has a bad and a good example for each of them. An
     * example of a post or of a document serves the texts of a session too. A rule other than a judgment rule names a
     * detector of the registry, and each detector serves a rule.
     */
    private fun writing(): List<Violation> {
        val rules = WritingRule.of(catalog)
        val path = "rules/${WritingRule.CATALOG}.toml"
        return rules.flatMap { rule ->
            val detector =
                Violation(path, null, "${rule.id}: names the detector ${rule.detector}, which no writing detector has")
                    .takeIf {
                        rule.detection != Detection.JUDGMENT && writingDetectors.none { it.name == rule.detector }
                    }
            val kinds =
                rule.unknownKinds.map {
                    Violation(
                        path,
                        null,
                        "${rule.id}: names the unknown kind of text $it"
                    )
                }
            val examples =
                rule.kinds
                    .filter { kind ->
                        rule.examples.none {
                            it.kind in WritingRule.exampleKinds(kind) && it.bad != null &&
                                it.good != null
                        }
                    }.map { Violation(path, null, "${rule.id}: has no bad and good example of the kind ${it.key}") }
            listOfNotNull(detector) + kinds + examples
        } +
            writingDetectors
                .filter { detector ->
                    rules.isNotEmpty() && rules.none { it.detector == detector.name }
                }.map {
                    Violation(it.javaClass.name, null, "is the writing detector ${it.name}, which no rule names")
                }
    }

    private fun mutation(): List<Violation> {
        val documented =
            resources
                .list("mutation")
                .keys
                .filter { it.endsWith("/README.md") }
                .map { it.substringBefore('/') }
        val tools = mutationAdapters.map { it.tool }
        return (tools - documented.toSet()).map {
            Violation("mutation/$it/README.md", null, "is missing for the adapter $it")
        } +
            (documented - tools.toSet()).map { Violation("mutation/$it/", null, "has no adapter") }
    }

    /** The names of the languages, frameworks, and tools of the adapters and the profiles, and of other tools. */
    private fun names(): List<String> =
        languages.flatMap { it.names + it.id } +
            profiles
                .flatMap { profile ->
                    profile.names + profile.framework.takeIf { it != profile.kind } +
                        profile.config.tables("native").mapNotNull { it.string("tool") }
                }.filterNotNull() +
            mutationAdapters.flatMap { it.names + it.tool } + TOOLS_WITHOUT_PROFILE

    private fun documents(documents: Map<String, String>): List<Violation> {
        val rendered = CatalogDocs(catalog, profiles, detectors, resources).render()
        return rendered.mapNotNull { (path, text) ->
            Violation(path, null, "is out of date. Run code-slop catalog --write-docs.").takeIf {
                documents[path] != text
            }
        } +
            (documents.keys - rendered.keys).sorted().map {
                Violation(it, null, "is no catalog of rules/. Delete it, or run code-slop catalog --write-docs.")
            }
    }

    private companion object {
        const val TESTS = "tests"
        private val CLASSES = Detection.entries.joinToString(", ") { it.name.lowercase() }

        /** Tools that a general rule must not name either, although no profile or adapter describes them yet. */
        private val TOOLS_WITHOUT_PROFILE =
            listOf(
                "Ruby",
                "Rust",
                "C#",
                "C++",
                "Gradle",
                "Maven",
                "npm",
                "pnpm",
                "Yarn",
                "pytest",
                "Hamcrest",
                "Kotest",
                "Cypress",
                "JaCoCo",
                "Docker",
                "GitHub",
                "GitHub Actions",
                "GitLab",
                "ESLint",
                "ktlint",
                "golangci-lint",
                "ArchUnit",
                "Konsist",
                "semgrep",
                "ast-grep",
                "Qodana",
                "SonarQube"
            )
    }
}
