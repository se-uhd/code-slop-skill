package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.mutation.MutationAdapter
import de.seuhd.codeslop.cli.tests.Detector

/**
 * Checks that the layers stay apart: every detector, profile entry, and adapter names a rule of a catalog, every
 * deterministic rule is detected or declared not applicable in each language, no general rule names a language, a
 * framework, or a tool, and the generated documents are current. `docs/design.md` describes the check.
 */
class CatalogCheck(
    private val resources: Resources,
    private val detectors: List<Detector>,
    private val mutationAdapters: List<MutationAdapter>,
    private val languages: List<LanguageAdapter>
) {
    private val catalog = Catalog.load(resources)
    private val profiles = Profile.load(resources)
    private val ids = catalog.rules.map { it.id }.toSet()

    fun check(documents: Map<String, String>): CheckResult =
        CheckResult(
            violations =
                references() + profileEntries() + coverage() + examples() + mutation() + vocabulary() +
                    documents(documents)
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

    private fun profileEntries(): List<Violation> =
        profiles.flatMap { profile ->
            val path = "profiles/${profile.id}/profile.toml"
            val covered = profile.config.tables("native").flatMap { it.strings("covers").orEmpty() }
            val unknown = (profile.entries + profile.notApplicable + covered).filter { it !in ids }
            val language = profile.language.takeIf { id -> languages.none { it.id == id } }
            unknown.map { Violation(path, null, "names the unknown rule $it") } +
                listOfNotNull(language?.let { Violation(path, null, "names the language $it, which has no adapter") })
        }

    private fun coverage(): List<Violation> {
        val deterministic = catalog.rules.filter { it.catalog == "tests" && it.detection == Detection.DETERMINISTIC }
        val detected = detectors.map { it.profile.substringBefore('/') }.filter { it != Detector.ANY }.toSet()
        return detected.sorted().flatMap { language ->
            val ofLanguage = profiles.filter { it.language == language }
            deterministic
                .filter { rule ->
                    detectors.none {
                        it.rule == rule.id &&
                            (it.profile == Detector.ANY || it.profile.startsWith("$language/"))
                    } &&
                        ofLanguage.none { rule.id in it.notApplicable }
                }.map {
                    Violation(
                        "profiles/$language/",
                        null,
                        "has no detector of ${it.id} and does not declare it not applicable"
                    )
                }
        }
    }

    private fun examples(): List<Violation> =
        detectors
            .filter { it.profile != Detector.ANY }
            .mapNotNull { detector ->
                val profile = profiles.firstOrNull { it.id == detector.profile } ?: return@mapNotNull null
                val entry = profile.config.tables("rule").firstOrNull { it.string("id") == detector.rule }
                val complete = entry?.string("bad") != null && entry.string("good") != null
                Violation(
                    "profiles/${profile.id}/profile.toml",
                    null,
                    "has no bad and good example of ${detector.rule}"
                ).takeIf { !complete }
            }.distinct()

    private fun mutation(): List<Violation> {
        val documented =
            resources
                .list(
                    "mutation"
                ).keys
                .filter { it.endsWith("/README.md") }
                .map { it.substringBefore('/') }
        val tools = mutationAdapters.map { it.tool }
        return (tools - documented.toSet()).map {
            Violation("mutation/$it/README.md", null, "is missing for the adapter $it")
        } +
            (documented - tools.toSet()).map { Violation("mutation/$it/", null, "has no adapter") }
    }

    private fun vocabulary(): List<Violation> {
        val names = vocabulary
        return catalog.rules.flatMap { rule ->
            listOf("title", "principle", "rationale", "fix").flatMap { field ->
                val text = rule.config.string(field).orEmpty()
                names
                    .filter { Regex("""(?i)(?<![\w-])${Regex.escape(it)}(?![\w-])""").containsMatchIn(text) }
                    .map { Violation("rules/${rule.catalog}.toml", null, "${rule.id}: the $field names $it") }
            }
        }
    }

    private fun documents(documents: Map<String, String>): List<Violation> =
        CatalogDocs(catalog, profiles, detectors, resources).render().mapNotNull { (path, text) ->
            Violation(path, null, "is out of date. Run code-slop catalog --write-docs.").takeIf {
                documents[path] !=
                    text
            }
        }

    /** The names of the languages, frameworks, and tools that a general rule must not use. */
    private val vocabulary: Set<String>
        get() {
            val generic = setOf("go", "shell", "testing", "node", "jvm", "comments")
            val fromLayers =
                languages.map { it.id } +
                    profiles.map {
                        it.id.substringAfter(
                            '/'
                        )
                    } + mutationAdapters.map { it.tool } +
                    profiles.flatMap { profile -> profile.config.tables("native").mapNotNull { it.string("tool") } }
            return (fromLayers.filter { it !in generic } + FIXED).toSet()
        }

    private companion object {
        val FIXED =
            listOf(
                "Java",
                "JavaScript",
                "Golang",
                "Python",
                "JUnit",
                "Spring",
                "Node.js",
                "PIT",
                "pitest",
                "Gradle",
                "Maven",
                "npm",
                "detekt",
                "ESLint",
                "ktlint",
                "golangci-lint",
                "ArchUnit",
                "Konsist",
                "semgrep",
                "ast-grep",
                "TLA+",
                "Alloy",
                "PlantUML"
            )
    }
}
