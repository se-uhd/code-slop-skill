package de.seuhd.codeslop.cli.vendored

import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.RepositoryPaths
import de.seuhd.codeslop.cli.writing.wrapLongParagraphs
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString

internal class Layout(
    vendor: Config,
    private val plugin: Resources,
    private val version: String,
    /** The Git hooks directory when `[review] required = true`, or else null. */
    val hooks: String? = null
) {
    val manifest: String = VendoredTexts.manifest(vendor)
    val launcher: String? = vendor.string("launcher").orDefault(DEFAULT_LAUNCHER)

    private val configuredRunner = vendor.string("runner")

    /** The runner, by default next to the launcher, where the launcher looks for it. */
    val runner: String? = configuredRunner.orDefault(launcher?.let(::runnerOf) ?: DEFAULT_RUNNER)
    val registrations: List<String> = vendor.strings("registrations") ?: listOf("claude", "codex")

    val lineEndings: Map<String, List<String>> = lineEndingsOf(listOfNotNull(launcher, runner))
    val piExtension: String? = vendor.string("pi-extension").orDefault(DEFAULT_PI_EXTENSION)

    /** The `pre-push` hook that runs `check-review` (ADR 016), in the Git hooks directory. */
    val prePush: String? = hooks?.takeIf { it.isNotEmpty() }?.let { "${it.trimEnd('/')}/$PRE_PUSH" }

    /** The directories for the skill copies, one for each client that reads its own directory. */
    val skillsDirs: List<String> =
        ((vendor.value("skills-dir") as? String)?.let(::listOf) ?: vendor.strings("skills-dir") ?: DEFAULT_SKILLS_DIRS)
            .distinct()
    val parts: List<String> = vendor.strings("catalog") ?: listOf("rules", PROFILES, MUTATION)
    val languages: List<String>? = vendor.strings("languages")

    private val skillFiles by lazy { plugin.list("skills") }
    private val bundled by lazy { skillFiles.keys.map { it.substringBefore('/') }.toSet() }
    private val configured = vendor.strings("skills")
    val skills: List<String> by lazy { (configured ?: DEFAULT_SKILLS).filter { it in bundled } }

    val problems: List<String> by lazy {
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
                        "[review] required = true needs a Git hooks directory in [hook] git-hooks-path " +
                            "for the pre-push hook."
                    ).takeIf { hooks?.isEmpty() == true }
                )
            )
            addAll(
                skills
                    .mapNotNull { skill -> READS[skill]?.takeIf { it in bundled && it !in skills }?.let(skill::to) }
                    .map { (skill, read) ->
                        "[vendor] skills names \"$skill\", which reads the files of \"$read\". " +
                            "Add \"$read\" to the list."
                    }
            )
            addAll(
                listOfNotNull(
                    (
                        "[vendor] runner = \"\" leaves out the runner, which the launcher, the skills, and the shell " +
                            "sampler run. Name a path, or remove the entry."
                    ).takeIf { runner == null },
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
                    "[vendor] launcher = \"$launcher\" may hold only letters, digits, '.', '_', '-', and '/'."
                        .takeIf { launcher != null && !TEMPLATE_PATH.matches(launcher) }
                )
            )
        }
    }

    val directories: List<String> by lazy { skillsDirs.flatMap { dir -> skills.map { "$dir/$it" } } + CATALOG }

    /**
     * Whether `vendor` writes [path] in this configuration or in an earlier one. A `pre-push` hook counts in any
     * directory, so that `vendor` deletes a hook that a manifest lists from before a change of `[review]` or `[hook]`.
     */
    fun manages(path: String): Boolean =
        path in setOfNotNull(launcher, runner, piExtension, DEFAULT_LAUNCHER, DEFAULT_RUNNER, DEFAULT_PI_EXTENSION) ||
            isPushHook(path) ||
            path in lineEndings || path in lineEndingsOf(listOf(DEFAULT_LAUNCHER, DEFAULT_RUNNER)) ||
            path.startsWith("$CATALOG/") ||
            skillsDirs.any { dir -> (bundled + DEFAULT_SKILLS).any { path.startsWith("$dir/$it/") } }

    /**
     * [text], the file [path] of a skill in [dir], with the paths of the catalog and the runner relative to the skill
     * in place of the plugin paths `<skill-dir>/../../code-slop/catalog/` and `<skill-dir>/../../hooks/code-slop.sh`.
     * It rewraps a Markdown paragraph that a longer path makes longer than 120 characters.
     */
    fun skillText(
        dir: String,
        skill: String,
        path: String,
        text: String
    ): String {
        val catalog = Path.of("$dir/$skill").relativize(Path.of(CATALOG)).invariantSeparatorsPathString
        val copy = withRunnerFrom("$dir/$skill", SKILL_DIR, text.replace(PLUGIN_CATALOG, "$SKILL_DIR$catalog/"))
        return if (path.endsWith(".md")) wrapLongParagraphs(copy) else copy
    }

    /**
     * [text], the file [path] of the catalog, such as `mutation/shell-sampler/mutation-run.sh`, with the path of the
     * runner relative to the directory of the copy in place of the path `$(dirname "$0")/../../hooks/code-slop.sh`.
     */
    fun catalogText(
        path: String,
        text: String
    ): String = withRunnerFrom("$CATALOG/${path.substringBeforeLast('/')}", SCRIPT_DIR, text)

    // ADR-020 text with the path of the runner relative to dir in place of the path after prefix in a file two levels
    // below the plugin root, such as a skill or a mutation tool
    private fun withRunnerFrom(
        dir: String,
        prefix: String,
        text: String
    ): String =
        runner?.let {
            val copy = Path.of(dir).relativize(Path.of(it)).invariantSeparatorsPathString
            text.replace("$prefix../../$RUNNER_SCRIPT", prefix + copy)
        } ?: text

    /** [text], a plugin template, with the configured launcher in place of [DEFAULT_LAUNCHER]. */
    fun withLauncher(text: String): String = launcher?.let { text.replace(DEFAULT_LAUNCHER, it) } ?: text

    /** [text], a plugin template, with the configured runner in place of the default one. */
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
        const val CATALOG = "${VendoredTexts.DATA_DIR}/catalog"
        const val PROFILES = "profiles"
        const val MUTATION = "mutation"

        /** The launcher that the plugin templates run, which `vendor` replaces with the configured one. */
        const val DEFAULT_LAUNCHER = ".claude/hooks/code-slop-hook.sh"
        private const val SKILL_DIR = "<skill-dir>/"
        private const val PLUGIN_CATALOG = "$SKILL_DIR../../code-slop/catalog/"

        /** The path of the runner in the plugin, from which `vendor` copies it. */
        const val RUNNER_SCRIPT = "hooks/code-slop.sh"
        private const val SCRIPT_DIR = "$(dirname \"$0\")/"

        // External: https://code.claude.com/docs/en/skills Claude Code reads .claude/skills, and Codex and pi read
        // .agents/skills, the project directory of the Agent Skills (docs/design.md, version of code-slop)
        private val DEFAULT_SKILLS_DIRS = listOf(".claude/skills", ".agents/skills")
        private const val DEFAULT_RUNNER = ".claude/hooks/code-slop.sh"
        const val PRE_PUSH = "pre-push"

        /** The name of the code-slop `pre-push` hook when the repository has its own, which then calls this one. */
        const val CALLED_PRE_PUSH = "code-slop-pre-push"
        private const val RUNNER_NAME = "code-slop.sh"
        private val TEMPLATE_PATH = Regex("[A-Za-z0-9._/-]+")
        private const val DEFAULT_PI_EXTENSION = ".pi/extensions/code-slop.ts"
        private val DEFAULT_SKILLS = listOf("review-tests", "review-tests-diff")

        /** The skill whose files each skill reads when it runs, so that `vendor` copies the two only together. */
        val READS = mapOf("review-tests-diff" to "review-tests", "adversarial-review-diff" to "adversarial-review")

        private val PUSH_HOOKS = setOf(PRE_PUSH, CALLED_PRE_PUSH)

        /** Whether [path] names a `pre-push` hook that `vendor` writes, in any directory. */
        fun isPushHook(path: String): Boolean = path.substringAfterLast('/') in PUSH_HOOKS
    }
}
