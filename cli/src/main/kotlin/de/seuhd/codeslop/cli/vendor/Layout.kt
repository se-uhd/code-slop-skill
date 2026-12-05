package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.RepositoryPaths
import de.seuhd.codeslop.cli.writing.wrapLongParagraphs
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString

internal class Layout(
    vendor: Config,
    plugin: Resources,
    version: String,
    hooks: String? = null
) {
    val manifest: String = vendor.string("manifest") ?: Vendor.MANIFEST
    val launcher: String? = vendor.string("launcher").orDefault(DEFAULT_LAUNCHER)

    private val configuredRunner = vendor.string("runner")

    /** The runner, by default next to the launcher, where the launcher looks for it. */
    val runner: String? = configuredRunner.orDefault(launcher?.let(::runnerOf) ?: DEFAULT_RUNNER)
    val registrations: List<String> = vendor.strings("registrations") ?: listOf("claude", "codex")

    val lineEndings: Map<String, List<String>> = lineEndingsOf(listOfNotNull(launcher, runner))
    val piExtension: String? = vendor.string("pi-extension").orDefault(DEFAULT_PI_EXTENSION)

    /** The hook `pre-push` that runs `check-review` (ADR 016), in the directory of the Git hooks. */
    val prePush: String? = hooks?.takeIf { it.isNotEmpty() }?.let { "${it.trimEnd('/')}/$PRE_PUSH" }

    /** The copy of the hook `pre-push` next to an own hook `pre-push` of the repository, which the own hook calls. */
    val calledPrePush: String? = prePush?.let { "${it.substringBeforeLast('/')}/$CALLED_PRE_PUSH" }

    /** The directories of the copies of the skills, one for each client that reads its own directory. */
    val skillsDirs: List<String> =
        ((vendor.value("skills-dir") as? String)?.let(::listOf) ?: vendor.strings("skills-dir") ?: DEFAULT_SKILLS_DIRS)
            .distinct()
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
        buildList {
            addAll(
                listOf(
                    "manifest" to manifest,
                    "launcher" to launcher,
                    "runner" to runner.takeIf { configuredRunner != null },
                    "pi-extension" to piExtension
                ).plus(skillsDirs.map { "skills-dir" to it }).mapNotNull { (key, path) ->
                    path?.let(RepositoryPaths::problem)?.let { "[vendor] $key = \"$path\" $it." }
                }
            )
            addAll(
                configured.orEmpty().filterNot { it in bundled }.map {
                    "[vendor] skills names \"$it\", which code-slop $version does not have."
                }
            )
            addAll(
                listOfNotNull(
                    (
                        "[review] required = true needs a directory of the Git hooks in [hook] git-hooks-path " +
                            "for the hook pre-push."
                    ).takeIf { hooks?.isEmpty() == true }
                )
            )
            addAll(
                missingSkills.map { (skill, read) ->
                    "[vendor] skills names \"$skill\", which reads the files of \"$read\". Add \"$read\" to the list."
                }
            )
            addAll(
                listOfNotNull(
                    "[vendor] runner = \"\" leaves out the runner, which the launcher needs.".takeIf {
                        launcher != null && runner == null
                    },
                    "[vendor] launcher = \"\" leaves out the launcher, which the pi extension runs.".takeIf {
                        launcher == null && piExtension != null
                    },
                    "[vendor] runner = \"$runner\" is not next to the launcher, which runs ${launcher?.let(
                        ::runnerOf
                    )}."
                        .takeIf {
                            configuredRunner != null && launcher != null && runner != null &&
                                runner != runnerOf(launcher)
                        },
                    "[vendor] launcher = \"$launcher\" has a character that is no letter, digit, '.', '_', '-', or '/'."
                        .takeIf { launcher != null && !TEMPLATE_PATH.matches(launcher) }
                )
            )
        }

    val directories: List<String> = skillsDirs.flatMap { dir -> skills.map { "$dir/$it" } } + CATALOG

    /**
     * Whether `vendor` writes [path] in this configuration or in an earlier one. A hook `pre-push` counts in any
     * directory, so that `vendor` deletes the hook of a manifest from before a change of `[review]` or of `[hook]`.
     */
    fun manages(path: String): Boolean =
        path in setOfNotNull(launcher, runner, piExtension, DEFAULT_LAUNCHER, DEFAULT_RUNNER, DEFAULT_PI_EXTENSION) ||
            isPushHook(path) ||
            path in lineEndings || path in lineEndingsOf(listOf(DEFAULT_LAUNCHER, DEFAULT_RUNNER)) ||
            path.startsWith("$CATALOG/") ||
            skillsDirs.any { dir -> (bundled + DEFAULT_SKILLS).any { path.startsWith("$dir/$it/") } }

    /**
     * The text of [text], the file [path] of a skill in [dir], with the path of the catalog relative to the skill,
     * which the plugin writes as `<skill-dir>/../../code-slop/catalog/`. A paragraph of Markdown that a longer path
     * makes longer than 120 characters is wrapped again.
     */
    fun skillText(
        dir: String,
        skill: String,
        path: String,
        text: String
    ): String {
        val catalog = Path.of("$dir/$skill").relativize(Path.of(CATALOG)).invariantSeparatorsPathString
        val copy = text.replace(PLUGIN_CATALOG, "<skill-dir>/$catalog/")
        return if (path.endsWith(".md")) wrapLongParagraphs(copy) else copy
    }

    /** [text], a template of the plugin, with the configured launcher in place of [DEFAULT_LAUNCHER]. */
    fun withLauncher(text: String): String = launcher?.let { text.replace(DEFAULT_LAUNCHER, it) } ?: text

    /** [text], a template of the plugin, with the configured runner in place of the default one. */
    fun withRunner(text: String): String = runner?.let { text.replace(DEFAULT_RUNNER, it) } ?: text

    private fun runnerOf(launcher: String): String =
        if ('/' in launcher) "${launcher.substringBeforeLast('/')}/$RUNNER_NAME" else RUNNER_NAME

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

        /** The launcher that the templates of the plugin run, which `vendor` replaces with the configured one. */
        const val DEFAULT_LAUNCHER = ".claude/hooks/code-slop-hook.sh"
        private const val PLUGIN_CATALOG = "<skill-dir>/../../code-slop/catalog/"

        // External: https://code.claude.com/docs/en/skills Claude Code reads .claude/skills, and Codex and pi read
        // .agents/skills, the project directory of the Agent Skills (docs/design.md, version of code-slop)
        private val DEFAULT_SKILLS_DIRS = listOf(".claude/skills", ".agents/skills")
        private const val DEFAULT_RUNNER = ".claude/hooks/code-slop.sh"
        const val PRE_PUSH = "pre-push"

        /** The name of the copy of the hook `pre-push` that an own hook `pre-push` of the repository calls. */
        const val CALLED_PRE_PUSH = "code-slop-pre-push"
        private const val RUNNER_NAME = "code-slop.sh"
        private val TEMPLATE_PATH = Regex("[A-Za-z0-9._/-]+")
        private const val DEFAULT_PI_EXTENSION = ".pi/extensions/code-slop.ts"
        private val DEFAULT_SKILLS = listOf("review-tests", "review-tests-diff")
        private val SIBLING = Regex("""<skill-dir>/\.\./([a-z0-9][a-z0-9-]*)""")

        private val PUSH_HOOKS = setOf(PRE_PUSH, CALLED_PRE_PUSH)

        /** Whether [path] names a hook `pre-push` that `vendor` writes, in any directory. */
        fun isPushHook(path: String): Boolean = path.substringAfterLast('/') in PUSH_HOOKS
    }
}
