package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.Checks
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.BaselineGuard
import de.seuhd.codeslop.cli.tests.HatchExample
import de.seuhd.codeslop.cli.tests.TestFiles
import de.seuhd.codeslop.cli.tests.TestScanCheck
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Files
import java.nio.file.Path

/**
 * Dispatches a hook event of Claude Code, Codex, or pi to the checks: a commit to the commit check and the test
 * scanner, an edited file to the Markdown check, which first writes what it generates, the test scanner, or the comment
 * check, a text that a tool call is about to post to the writing rules, and the end of a turn to the test scanner and
 * the checks of the texts over the files that the session touched (ADR 010). With [session], it runs only the parts of
 * the session instead (`SessionHook`). It acts only in the worktrees of the repository of [project], or in any
 * repository when [project] is null.
 */
class Dispatcher(
    project: Path?,
    private val tests: Check = TestScanCheck(),
    private val texts: TextRules = TextRules.bundled,
    private val session: Boolean = false
) {
    private val worktrees = Worktrees(project)
    private val stopHook = StopHook(worktrees, tests)
    private val sessionHook = SessionHook(worktrees, texts)

    fun handle(event: HookEvent): HookOutput =
        when {
            session -> sessionHook.handle(event)
            event.isStop -> stopHook.handle(event)
            event.name == "UserPromptSubmit" -> prompt(event)
            event.name == "PreToolUse" -> beforeTool(event)
            else -> postToolUse(event)
        }

    /**
     * Before a tool call: the texts that it posts where others read them, in a repository whose `[hook] posts` is
     * true, which the [TextGuard] refuses with their findings, and asks the user about when the agent sends them again.
     */
    private fun beforeTool(event: HookEvent): HookOutput {
        val root = worktrees.of(event.cwd)
        val session = root?.let { worktrees.session(it, event.sessionId) }
        val config =
            if (root == null ||
                session == null
            ) {
                Config.EMPTY
            } else {
                Config.committed(root, session.read().start(root))
            }
        val posts = if (config.bool("hook.posts") == true) posts(event, config) else emptyList()
        if (root == null || session == null || posts.isEmpty()) return HookOutput(CheckResult.EXIT_CLEAN)
        val findings = texts.check(root, config, SessionText.POST, posts)
        val maxBlocks = config.int("hook.stop-blocks") ?: StopGuard.DEFAULT_MAX_BLOCKS
        val guard = TextGuard(session, maxBlocks, HatchExample(config).directive())
        return HookOutput.beforeTool(guard.decide(SessionText.POST, posts, findings, event.canAsk, event.toolUseId))
    }

    /** The texts that the call of [event] posts: those of a shell command, or of a tool of `[[hook.post-tools]]`. */
    private fun posts(
        event: HookEvent,
        config: Config
    ): List<Text> =
        if (event.tool in SHELLS) {
            event.command?.let { Posts.ofCommand(it, event.cwd) }.orEmpty()
        } else {
            Posts.ofTool(event, PostTool.of(config))
        }

    /**
     * The start of a turn: records the HEAD of each worktree, so that a later commit check sees whether HEAD moved, and
     * the baseline of the worktree, which the Stop hook compares with (ADR 012), and deletes the records of sessions
     * that ended long ago.
     */
    private fun prompt(event: HookEvent): HookOutput {
        (worktrees.of(event.cwd) ?: worktrees.project?.let(worktrees::of))?.let { root ->
            Session.prune(Session.stateDir(worktrees.commonDir(root)))
            val baseline = runCatching { BaselineGuard(root, Config.committed(root)).working() }.getOrNull()
            worktrees.session(root, event.sessionId).update { record ->
                record.copy(
                    heads = Git.worktreeHeads(root),
                    baselines = baseline?.let { mapOf(root.toString() to it) }.orEmpty(),
                    refusals = record.refusals - SessionText.POST.key
                )
            }
        }
        return HookOutput(CheckResult.EXIT_CLEAN)
    }

    private fun postToolUse(event: HookEvent): HookOutput {
        val result =
            if (event.tool in SHELLS) {
                event.command
                    ?.let { Commands.commitDirectories(it, event.cwd) }
                    .orEmpty()
                    .mapNotNull(worktrees::of)
                    .distinct()
                    .filter { root -> headMoved(root, event.sessionId) }
                    .fold(CheckResult()) { sum, root -> sum + commit(root, event.sessionId) }
            } else {
                val edited = Commands.editedFiles(event)
                val removed = Commands.removedFiles(event)
                worktrees.group(edited + removed).entries.fold(CheckResult()) { sum, (root, files) ->
                    val existing = files.filter { it in edited }
                    val record =
                        worktrees.session(root, event.sessionId).update { record ->
                            record.copy(touched = (record.touched + existing.map { it.toString() }).distinct())
                        }
                    val config = Config.committed(root, record.start(root))
                    sum + edits(root, config, existing, worktrees.named(root, files))
                }
            }
        return HookOutput.of(result, event.name)
    }

    /**
     * Whether HEAD of the worktree [root] moved since the session saw it last, which a command that names `git commit`
     * needs before its commit is checked. Without a record, such as after a client that sends no `UserPromptSubmit`,
     * HEAD counts as moved.
     */
    private fun headMoved(
        root: Path,
        sessionId: String?
    ): Boolean {
        val head = Git.run(root, "rev-parse", "-q", "--verify", "HEAD") ?: return false
        var seen: String? = null
        worktrees.session(root, sessionId).update { record ->
            seen = record.heads[root.toString()]
            record.copy(heads = record.heads + (root.toString() to head))
        }
        return seen != head
    }

    /** The checks of the commit at HEAD, by the configuration of the start of the turn (ADR 012). */
    private fun commit(
        root: Path,
        sessionId: String?
    ): CheckResult {
        val config = Config.committed(root, worktrees.session(root, sessionId).read().start(root))
        val notes = gitHooksNote(root, config)
        val target = CheckTarget.Commits("HEAD^!")
        val message = if (config.hookEnabled("commit")) Checks.commit.runSafely(root, config, target) else CheckResult()
        val files = Git.commitFiles(root, "HEAD")
        val tests =
            if (config.hookEnabled("tests")) {
                tests.runSafely(root, config, target) + weakened(root, config, "HEAD^", files)
            } else {
                CheckResult()
            }
        val allow = HatchExample(config).directive()
        return CheckResult(notes = notes) +
            message.withAdvice("Rewrite the message with git commit --amend before the commit leaves this clone.") +
            tests.withAdvice("Fix the tests and amend the commit, or allow a justified case: $allow.") +
            baseline(root, config, "HEAD^", files + Git.commitFiles(root, "HEAD", "D"))
    }

    /** The checks of the [files] that an edit tool changed, and the guard of the baseline when [named] names it. */
    private fun edits(
        root: Path,
        config: Config,
        files: List<Path>,
        named: List<String>
    ): CheckResult {
        val relative = worktrees.relative(root, files)
        val tested = relative.filter(TestFiles(config)::isTest)
        val scan =
            if (tested.isNotEmpty() && config.hookEnabled("tests")) {
                tests.runSafely(root, config, CheckTarget.Files(tested.map { Path.of(it) }))
            } else {
                CheckResult()
            }
        return textChecks(root, config, relative, fix = true) + scan + baseline(root, config, "HEAD", named)
    }

    /**
     * A2 of the baseline after a tool call that changed [paths]: the baseline of the working tree against the one of
     * [revision], when [paths] name either baseline or a configuration file (ADR 012).
     */
    private fun baseline(
        root: Path,
        config: Config,
        revision: String,
        paths: List<String>
    ): CheckResult {
        if (!config.hookEnabled("tests")) return CheckResult()
        val guard = BaselineGuard(root, config)
        val base = guard.at(revision)
        return if (guard.concerns(paths, base)) guarded(root, config, base, revision) else CheckResult()
    }

    private fun gitHooksNote(
        root: Path,
        config: Config
    ): List<String> {
        val expected = config.string("hook.git-hooks-path") ?: ".githooks"
        if (expected.isEmpty() || !Files.isDirectory(root.resolve(expected))) return emptyList()
        return if (Git.run(root, "config", "core.hooksPath") == expected) {
            emptyList()
        } else {
            listOf(
                "The Git hooks of this repository are off in this clone, so git does not check a message before the " +
                    "commit. Run mise install, which enables them with git config core.hooksPath $expected."
            )
        }
    }

    private fun CheckResult.withAdvice(advice: String): CheckResult =
        if (violations.isEmpty()) this else copy(notes = notes + advice)

    private companion object {
        /** The shell tools: `Bash` of Claude Code and Codex, and `bash` and `powershell` of pi. */
        private val SHELLS = setOf("bash", "powershell")
    }
}
