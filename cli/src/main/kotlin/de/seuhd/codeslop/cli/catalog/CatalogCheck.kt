package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.check.AvoidedWords
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.mutation.MutationAdapter
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.writing.CatalogInstructions
import de.seuhd.codeslop.cli.writing.WritingDetector
import de.seuhd.codeslop.cli.writing.WritingDetectors
import de.seuhd.codeslop.cli.writing.WritingRule

/**
 * Checks that the layers stay apart. Every detector, profile entry, reference, and adapter names something that
 * exists, and every rule has a known detection class. Every deterministic rule is detected or declared not applicable
 * in each profile, and no general rule names a language, a framework, or a tool. No catalog or profile uses one of the
 * [words] that the repository avoids, and the generated documents are current. Every writing rule names known kinds of
 * text with a bad and a good example of each, and candidate words that its words list. The prose fields of the
 * catalogs pass the writing rules of [instructions], [Keys] checks the keys, and `docs/design.md` describes the check.
 */
class CatalogCheck(
    private val resources: Resources,
    private val detectors: List<Detector>,
    private val mutationAdapters: List<MutationAdapter>,
    private val languages: List<LanguageAdapter>,
    private val implementations: Implementations = Implementations(null),
    private val words: AvoidedWords = AvoidedWords(emptyMap()),
    private val writingDetectors: List<WritingDetector> = WritingDetectors.all,
    private val instructions: CatalogInstructions? = null,
    private val repositories: List<String> = emptyList()
) {
    private val catalog = Catalog.load(resources)
    private val profiles = Profile.load(resources)
    private val ids = catalog.rules.map { it.id }.toSet()
    private val profileIds = profiles.map { it.id }.toSet()
    private val languageIds = languages.map { it.id }.toSet()
    private val detectorRules = detectors.map { it.rule }.toSet()
    private val writingDetectorNames = writingDetectors.map { it.name }.toSet()
    private val texts = CatalogTexts(resources, catalog, profiles)

    /** Checks the layers, and compares [documents], the files of `docs/catalog/` by path, with the rendered ones. */
    fun check(documents: Map<String, String>): CheckResult =
        CheckResult(
            violations =
                buildList {
                    addAll(references())
                    addAll(detection())
                    addAll(checkedBy())
                    addAll(profileEntries())
                    addAll(texts.citations())
                    addAll(Coverage(catalog.rules, profiles, detectors).gaps())
                    addAll(examples())
                    addAll(mutation())
                    addAll(texts.vocabulary(Vocabulary(names() + repositories)))
                    addAll(texts.avoided(words))
                    addAll(writing())
                    addAll(documents(documents))
                    addAll(Keys(resources, catalog, writingDetectors).violations(documents))
                    addAll(instructions?.violations().orEmpty())
                }
        )

    private fun references(): List<Violation> =
        detectors.flatMap { detector ->
            val name = detector.javaClass.name
            listOfNotNull(
                Violation(name, null, "names the unknown rule ${detector.rule}").takeIf { detector.rule !in ids },
                Violation(name, null, "names the unknown profile ${detector.profile}").takeIf {
                    detector.profile != Detector.ANY && detector.profile !in profileIds
                }
            )
        } +
            catalog.rules.groupBy { it.id }.filterValues { it.size > 1 }.keys.map {
                Violation("rules/", null, "defines the rule $it more than once")
            }

    private fun detection(): List<Violation> =
        catalog.rules.mapNotNull { rule ->
            val path = "rules/${rule.catalog}.toml"
            when (rule.detection) {
                null -> {
                    val value = rule.config.string("detection").orEmpty()
                    Violation(path, null, "${rule.id}: the detection class '$value' is none of $CLASSES")
                }

                Detection.JUDGMENT if rule.id in detectorRules -> {
                    Violation(path, null, "${rule.id}: a judgment rule has a detector")
                }

                else -> {
                    null
                }
            }
        }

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
            val unknown =
                buildList {
                    addAll(profile.entries)
                    addAll(profile.notApplicable)
                    addAll(covered)
                }.filter { it !in ids }
            val language = profile.language.takeIf { it !in languageIds }
            unknown.map { Violation(path, null, "names the unknown rule $it") } +
                listOfNotNull(language?.let { Violation(path, null, "names the language $it, which has no adapter") })
        }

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

    private fun writing(): List<Violation> {
        val rules = WritingRule.of(catalog)
        val named = rules.map { it.detector }.toSet()
        val path = "rules/${WritingRule.CATALOG}.toml"
        return rules.flatMap { rule ->
            val detector =
                Violation(path, null, "${rule.id}: names the detector ${rule.detector}, which no writing detector has")
                    .takeIf { rule.detection != Detection.JUDGMENT && rule.detector !in writingDetectorNames }
            val kinds =
                rule.unknownKinds.map {
                    Violation(
                        path,
                        null,
                        "${rule.id}: names the unknown kind of text $it"
                    )
                } +
                    rule.unknownVerbClasses.map {
                        Violation(path, null, "${rule.id}: names the unknown class of verbs $it")
                    }
            val examples =
                rule.kinds
                    .filter { kind ->
                        rule.examples.none {
                            it.kind in WritingRule.exampleKinds(kind) && it.bad != null &&
                                it.good != null
                        }
                    }.map { Violation(path, null, "${rule.id}: has no bad and good example of the kind ${it.key}") }
            val candidates =
                (rule.candidateWords - rule.words.keys).map {
                    Violation(path, null, "${rule.id}: names the candidate word $it, which its words do not list")
                }
            buildList {
                addAll(listOfNotNull(detector))
                addAll(kinds)
                addAll(examples)
                addAll(candidates)
            }
        } +
            writingDetectors
                .filter { rules.isNotEmpty() && it.name !in named }
                .map {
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

    private fun names(): List<String> =
        buildList {
            addAll(languages.flatMap { it.names + it.id })
            addAll(
                profiles
                    .flatMap { profile ->
                        buildList {
                            addAll(profile.names)
                            add(profile.framework.takeIf { it != profile.kind })
                            addAll(profile.config.tables("native").mapNotNull { it.string("tool") })
                        }
                    }.filterNotNull()
            )
            addAll(mutationAdapters.flatMap { it.names + it.tool })
            addAll(TOOLS_WITHOUT_PROFILE)
        }

    private fun documents(documents: Map<String, String>): List<Violation> {
        val rendered = CatalogDocs(catalog, profiles, detectors, resources).render()
        return rendered.mapNotNull { (path, text) ->
            Violation(path, null, "is out of date. Run code-slop catalog --write-docs.").takeIf {
                documents[path] != text
            }
        } +
            (documents.keys - rendered.keys).sorted().map {
                Violation(it, null, "is no catalog of rules/. Delete it.")
            }
    }

    private companion object {
        const val TESTS = "tests"
        private val CLASSES = Detection.entries.joinToString(", ") { it.name.lowercase() }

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
