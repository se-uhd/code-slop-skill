package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.Checks
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.BaselineGuard
import de.seuhd.codeslop.cli.tests.ExemptionExample
import de.seuhd.codeslop.cli.tests.TestFiles
import de.seuhd.codeslop.cli.tests.TestScanCheck
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Files
import java.nio.file.Path

/**
 * Dispatches a hook event of Claude Code, Codex, or pi to the checks. A commit goes to the commit check and the test
 * scanner. An edited file goes to the Markdown check, which first writes what it generates, the test scanner, or the
 * checks of comments and messages. A text that a tool call is about to post goes to the writing rules. The end of a
 * turn goes to the test scanner and the checks of the texts over the touched files (ADR 010). A prompt records the
 * baseline (ADR 012) and the HEAD of each worktree, so that only a moved HEAD makes a commit. With [session], it runs
 * only the parts of the session (`SessionHook`). It acts in the repository of [project], or anywhere when it is null.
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

    private fun beforeTool(event: HookEvent): HookOutput {
        val root = worktrees.of(event.cwd)
        val session = root?.let { worktrees.session(it, event.sessionId) }
        val config = if (root == null || session == null) Config.EMPTY else session.read().config(root)
        val posts = if (config.bool("hook.posts") == true) posts(event, config) else Found()
        if (root == null || session == null || posts.isEmpty()) return HookOutput(CheckResult.EXIT_CLEAN)
        val findings =
            if (posts.texts.isEmpty()) {
                TextFindings()
            } else {
                texts.check(
                    root,
                    config,
                    SessionText.POST,
                    posts.texts
                )
            }
        val maxBlocks = config.int("hook.stop-blocks") ?: StopGuard.DEFAULT_MAX_BLOCKS
        val guard = TextGuard(session, maxBlocks, ExemptionExample(config).directive())
        val hashed =
            posts.texts +
                if (posts.unreadable.isEmpty()) emptyList() else listOf(Text("command", event.command.orEmpty()))
        val decision =
            guard.decide(SessionText.POST, hashed, findings, event.client, event.toolUseId, posts.unreadable)
        return HookOutput.beforeTool(decision)
    }

    private fun posts(
        event: HookEvent,
        config: Config
    ): Found =
        if (event.tool in SHELLS) {
            event.command?.let { Posts.ofCommand(it, event.cwd) } ?: Found()
        } else {
            Found(Posts.ofTool(event, PostTool.of(config)))
        }

    private fun prompt(event: HookEvent): HookOutput {
        (worktrees.of(event.cwd) ?: worktrees.project?.let(worktrees::of))?.let { root ->
            Session.prune(Session.stateDir(worktrees.commonDir(root)))
            val baseline = runCatching { BaselineGuard(root, Config.committed(root)).working() }.getOrNull()
            val heads = Git.worktreeHeads(root)
            worktrees.session(root, event.sessionId).update { record ->
                record.started(root, heads).copy(
                    heads = heads,
                    baselines = baseline?.let { mapOf(root.toString() to it) }.orEmpty(),
                    refusals = record.refusals - SessionText.POST.key,
                    decisions = emptyMap()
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
                    val config = record.config(root)
                    sum + edits(root, config, existing, worktrees.named(root, files))
                }
            }
        return HookOutput.of(result, event.name)
    }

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

    private fun commit(
        root: Path,
        sessionId: String?
    ): CheckResult {
        // ADR-012 the configuration that HEAD held at the start of the turn
        val config = worktrees.session(root, sessionId).read().config(root)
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
        val allow = ExemptionExample(config).directive()
        return CheckResult(notes = notes) +
            message.withAdvice("Rewrite the message with git commit --amend before the commit leaves this clone.") +
            tests.withAdvice("Fix the tests and amend the commit, or allow a justified case: $allow.") +
            baseline(root, config, "HEAD^", files + Git.commitFiles(root, "HEAD", "D"))
    }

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
        private val SHELLS = setOf("bash", "powershell")
    }
}
