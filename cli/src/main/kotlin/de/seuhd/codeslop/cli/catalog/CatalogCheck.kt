package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.mutation.MutationAdapter
import de.seuhd.codeslop.cli.tests.Detector

/**
 * Checks the rules, profiles, detectors, and adapters against each other, as described in `docs/design.md`. Each
 * detector, profile entry, reference, and adapter must name something that exists, and each rule needs a known value
 * of the field `detection`. Each profile must detect each deterministic rule or declare it not applicable. A rule must
 * not name a language, a framework, or a tool, and the generated documents must be current. [Keys] checks the keys.
 */
class CatalogCheck(
    private val resources: Resources,
    private val detectors: List<Detector>,
    private val mutationAdapters: List<MutationAdapter>,
    private val languages: List<LanguageAdapter>,
    private val implementations: Implementations = Implementations(null),
    private val repositories: List<String> = emptyList()
) {
    private val catalog = Catalog.load(resources)
    private val profiles = Profile.load(resources)
    private val ids = catalog.ids
    private val profileIds = profiles.map { it.id }.toSet()
    private val languageIds = languages.map { it.id }.toSet()
    private val detectorRules = detectors.map { it.rule }.toSet()
    private val texts = CatalogTexts(resources, catalog, profiles)

    /** Checks the layers, and compares [documents], the files in `docs/catalog/` by path, with the rendered ones. */
    fun check(documents: Map<String, String>): CheckResult =
        CheckResult(
            issues =
                buildList {
                    addAll(references())
                    addAll(Variations(catalog, profiles, detectorRules).issues())
                    addAll(checkedBy())
                    addAll(profileEntries())
                    addAll(tools())
                    addAll(texts.citations())
                    addAll(Coverage(catalog, profiles, detectors).gaps())
                    addAll(examples())
                    addAll(mutation())
                    addAll(texts.vocabulary(Vocabulary(names() + repositories)))
                    addAll(documents(documents))
                    addAll(Keys(resources, catalog).issues())
                }
        )

    private fun references(): List<Issue> =
        detectors.flatMap { detector ->
            val name = detector.javaClass.name
            listOfNotNull(
                Issue(name, null, "names the unknown rule ${detector.rule}", kind = UNKNOWN_RULE)
                    .takeIf { detector.rule !in ids },
                Issue(name, null, "names the unknown profile ${detector.profile}", kind = UNKNOWN_RULE).takeIf {
                    detector.profile != Detector.ANY && detector.profile !in profileIds
                }
            )
        } +
            catalog.rules.groupBy { it.id }.filterValues { it.size > 1 }.keys.map {
                Issue("rules/", null, "defines the rule $it more than once", kind = DUPLICATE)
            }

    private fun checkedBy(): List<Issue> =
        catalog.all
            .filter { rule ->
                rule.detection == Detection.DETERMINISTIC &&
                    (rule.catalog != TESTS || rule.config.strings("checked-by") != null)
            }.flatMap { rule ->
                val path = "rules/${rule.catalog}.toml"
                val entries = rule.config.strings("checked-by").orEmpty()
                if (entries.isEmpty()) {
                    listOf(
                        Issue(
                            path,
                            null,
                            "${name(rule)}: a deterministic rule must name its checks in checked-by",
                            kind = CHECKED_BY
                        )
                    )
                } else {
                    entries.filterNot(implementations::exists).map {
                        Issue(
                            path,
                            null,
                            "${name(rule)}: checked-by names $it, which does not exist",
                            kind = CHECKED_BY
                        )
                    }
                }
            }

    private fun profileEntries(): List<Issue> =
        profiles.flatMap { profile ->
            val path = "profiles/${profile.id}/profile.toml"
            val covered = profile.config.tables("native").flatMap { it.strings("covers").orEmpty() }
            val unknown =
                buildList {
                    addAll(profile.entries.map { it.id })
                    addAll(profile.notApplicable.map { it.id })
                    addAll(covered)
                }.filter { it !in ids }.distinct()
            val language = profile.language.takeIf { it !in languageIds && profile.kind != ToolSuggestions.TOOLS }
            unknown.map { Issue(path, null, "names the unknown rule $it", kind = PROFILE_REFERENCE) } +
                listOfNotNull(
                    language?.let {
                        Issue(path, null, "names the language $it, which has no adapter", kind = PROFILE_REFERENCE)
                    }
                )
        }

    // ADR-022 a tool has a name, and a variation that its field variations names keeps no detector of code-slop
    private fun tools(): List<Issue> =
        profiles.flatMap { profile ->
            val path = "profiles/${profile.id}/profile.toml"
            profile.config.tables("native").flatMap { native ->
                val tool = native.string("tool")
                val unnamed =
                    listOfNotNull(
                        Issue(path, null, "has a tool without a name", kind = TOOL_WITHOUT_NAME)
                            .takeIf { tool.isNullOrBlank() }
                    )
                unnamed +
                    decided(profile, native).map { [id, title] ->
                        Issue(
                            path,
                            null,
                            "the tool $tool decides the variation \"$title\" of $id, which a detector of code-slop " +
                                "still reports. Remove the detector and its profile entry.",
                            kind = TOOL_VARIATION
                        )
                    }
            }
        }

    private fun decided(
        profile: Profile,
        native: Config
    ): List<Pair<String, String>> {
        val titles = native.strings("variations").orEmpty()
        return native.strings("covers").orEmpty().flatMap { id ->
            val rules = catalog.reporting(id)
            val detected = detectors.any { it.rule == id && it.profile == profile.id }
            catalog
                .variationsOf(id)
                .filter { variation ->
                    variation.title in titles && detected && profile.entries.any { it.names(variation, rules) }
                }.map { id to it.title }
        }
    }

    private fun examples(): List<Issue> =
        detectors
            .flatMap { detector ->
                if (detector.profile == Detector.ANY) {
                    listOf(
                        Issue(
                            "profiles/",
                            null,
                            "has no bad and good example of ${detector.rule}",
                            kind = EXAMPLES
                        ).takeIf {
                            profiles.none { complete(it, detector.rule) }
                        }
                    )
                } else {
                    profiles.filter { it.id == detector.profile && !complete(it, detector.rule) }.map {
                        val path = "profiles/${it.id}/profile.toml"
                        Issue(path, null, "has no bad and good example of ${detector.rule}", kind = EXAMPLES)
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

    private fun mutation(): List<Issue> {
        val documented =
            resources
                .list("mutation")
                .keys
                .filter { it.endsWith("/README.md") }
                .map { it.substringBefore('/') }
        val tools = mutationAdapters.map { it.tool }
        return (tools - documented.toSet()).map {
            Issue("mutation/$it/README.md", null, "is missing for the adapter $it", kind = ADAPTER)
        } +
            (documented - tools.toSet()).map { Issue("mutation/$it/", null, "has no adapter", kind = ADAPTER) }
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

    private fun documents(documents: Map<String, String>): List<Issue> {
        val rendered = CatalogDocs(catalog, profiles, detectors).render()
        return rendered.mapNotNull { [path, text] ->
            Issue(path, null, "is out of date. Run gradle :cli:writeCatalogDocuments.", kind = OUTDATED).takeIf {
                documents[path] != text
            }
        } +
            (documents.keys - rendered.keys).sorted().map {
                Issue(it, null, "is no document that the rule sets generate. Delete it.", kind = OUTDATED)
            }
    }

    private companion object {
        const val TESTS = "tests"
        const val UNKNOWN_RULE = "detector-of-unknown-rule"
        const val DUPLICATE = "duplicate-rule-id"
        const val CHECKED_BY = "missing-checked-by"
        const val PROFILE_REFERENCE = "unknown-profile-reference"
        const val TOOL_WITHOUT_NAME = "tool-without-name"
        const val TOOL_VARIATION = "detector-of-tool-variation"
        const val EXAMPLES = "detector-without-examples"
        const val ADAPTER = "adapter-without-readme"
        const val OUTDATED = "outdated-catalog-document"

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
