package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.RepositoryPaths

internal class Layout(
    vendor: Config,
    plugin: Resources,
    version: String
) {
    val manifest: String = vendor.string("manifest") ?: "${Vendor.DATA_DIR}/vendor.tsv"
    val launcher: String? = vendor.string("launcher").orDefault(DEFAULT_LAUNCHER)
    val runner: String? = vendor.string("runner").orDefault(DEFAULT_RUNNER)
    val registrations: List<String> = vendor.strings("registrations") ?: listOf("claude", "codex")

    val lineEndings: Map<String, List<String>> = lineEndingsOf(listOfNotNull(launcher, runner))
    val piExtension: String? = vendor.string("pi-extension").orDefault(DEFAULT_PI_EXTENSION)
    val skillsDir: String = vendor.string("skills-dir") ?: ".claude/skills"
    val parts: List<String> = vendor.strings("catalog") ?: listOf("rules", PROFILES, MUTATION)
    val languages: List<String>? = vendor.strings("languages")
    private val skillFiles = plugin.list("skills")
    private val bundled = skillFiles.keys.map { it.substringBefore('/') }.toSet()
    private val configured = vendor.strings("skills")
    val skills: List<String> = (configured ?: DEFAULT_SKILLS).filter { it in bundled }
    private val missingSkills: List<Pair<String, String>> =
        skills.flatMap { skill ->
            SIBLING
                .findAll(skillFiles["$skill/SKILL.md"].orEmpty())
                .map { it.groupValues[1] }
                .filter { it in bundled && it !in skills }
                .distinct()
                .map { skill to it }
        }

    val problems: List<String> =
        listOf(
            "manifest" to manifest,
            "launcher" to launcher,
            "runner" to runner,
            "pi-extension" to piExtension,
            "skills-dir" to skillsDir
        ).mapNotNull { (key, path) ->
            path?.let(RepositoryPaths::problem)?.let { "[vendor] $key = \"$path\" $it." }
        } +
            configured.orEmpty().filterNot { it in bundled }.map {
                "[vendor] skills names \"$it\", which code-slop $version does not have."
            } +
            missingSkills.map { (skill, read) ->
                "[vendor] skills names \"$skill\", which reads the files of \"$read\". Add \"$read\" to the list."
            } +
            listOfNotNull(
                "[vendor] runner = \"\" leaves out the runner, which the launcher needs.".takeIf {
                    launcher != null && runner == null
                }
            )

    val directories: List<String> = skills.map { "$skillsDir/$it" } + CATALOG

    fun manages(path: String): Boolean =
        path in setOfNotNull(launcher, runner, piExtension, DEFAULT_LAUNCHER, DEFAULT_RUNNER, DEFAULT_PI_EXTENSION) ||
            path in lineEndings || path in lineEndingsOf(listOf(DEFAULT_LAUNCHER, DEFAULT_RUNNER)) ||
            path.startsWith("$CATALOG/") ||
            (bundled + DEFAULT_SKILLS).any { path.startsWith("$skillsDir/$it/") }

    private fun lineEndingsOf(scripts: List<String>): Map<String, List<String>> =
        scripts
            .filter { '/' in it }
            .groupBy({ "${it.substringBeforeLast('/')}/.gitattributes" }, { it.substringAfterLast('/') })

    private fun String?.orDefault(default: String): String? =
        when (this) {
            null -> default
            "" -> null
            else -> this
        }

    companion object {
        const val CATALOG = "${Vendor.DATA_DIR}/catalog"
        const val PROFILES = "profiles"
        const val MUTATION = "mutation"
        private const val DEFAULT_LAUNCHER = ".claude/hooks/code-slop-hook.sh"
        private const val DEFAULT_RUNNER = ".claude/hooks/code-slop.sh"
        private const val DEFAULT_PI_EXTENSION = ".pi/extensions/code-slop.ts"
        private val DEFAULT_SKILLS = listOf("review-tests", "review-tests-diff")
        private val SIBLING = Regex("""<skill-dir>/\.\./([a-z0-9][a-z0-9-]*)""")
    }
}
