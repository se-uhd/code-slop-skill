package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.Checks
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.review.Witness
import de.seuhd.codeslop.cli.tests.BaselineGuard
import de.seuhd.codeslop.cli.tests.ExemptionExample
import de.seuhd.codeslop.cli.tests.Scanner
import de.seuhd.codeslop.cli.tests.TestScanCheck
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Path

/**
 * Dispatches a hook event of Claude Code, Codex, or pi to the checks. A commit goes to the commit check and the test
 * scanner, and an edited file to the checks of its kind. A text that a call posts goes to the writing rules, and the
 * end of a turn to the checks of the touched files (ADR 010). A subagent goes to the [Witness] of a review record,
 * and a shell command to the [ReviewHooks] (ADR 016). A prompt records the baseline (ADR 012) and the HEAD of each
 * worktree. With [session], it runs only the parts of the session (`SessionHook`).
 */
class Dispatcher(
    private val project: Path?,
    private val tests: Check = TestScanCheck(),
    private val texts: TextRules = TextRules.bundled,
    private val session: Boolean = false,
    private val witness: Witness = Witness()
) {
    /** The output of the hook for [event], from the facts of the repositories at the time of the call. */
    fun handle(event: HookEvent): HookOutput = Decision(Worktrees(project)).handle(event)

    private inner class Decision(
        private val worktrees: Worktrees
    ) {
        private val stopHook = StopHook(worktrees, tests)
        private val sessionHook = SessionHook(worktrees, texts)
        private val reviews = ReviewHooks(worktrees)

        fun handle(event: HookEvent): HookOutput =
            when {
                session -> {
                    sessionHook.handle(event)
                }

                event.name == "SubagentStop" -> {
                    HookOutput(CheckResult.EXIT_CLEAN).also { witness(event) }
                }

                event.isStop -> {
                    stopHook.handle(event)
                }

                event.name == "UserPromptSubmit" -> {
                    prompt(event)
                }

                event.name == "PreToolUse" -> {
                    reviews.beforeShell(event)?.let(HookOutput::beforeTool) ?: beforeTool(event.also(::witness))
                }

                else -> {
                    postToolUse(event.also(::witness))
                }
            }

        private fun witness(event: HookEvent) {
            val root = worktrees.of(event.cwd)
            if (root != null && witness.concerns(event)) {
                val session = worktrees.session(root, event.sessionId)
                val required = worktrees.config(root, session.read()).bool("review.required") == true
                if (required) witness.record(event, session)
            }
        }

        private fun beforeTool(event: HookEvent): HookOutput {
            val root = worktrees.of(event.cwd)
            val session = root?.let { worktrees.session(it, event.sessionId) }
            val config = if (root == null || session == null) Config.EMPTY else worktrees.config(root, session.read())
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
            val guard = TextGuard(session, StopGuard.maxBlocks(config), ExemptionExample(config).directive())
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
                val record =
                    worktrees.session(root, event.sessionId).update { record ->
                        record.started(root, heads).copy(
                            heads = heads,
                            baselines = baseline?.let { mapOf(root.toString() to it) }.orEmpty(),
                            refusals = record.refusals - SessionText.POST.key,
                            decisions = emptyMap()
                        )
                    }
                reviews.started(root, worktrees.config(root, record))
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
                        val config = worktrees.config(root, record)
                        sum + edits(root, config, existing, worktrees.named(root, files))
                    }
                }
            return reviews.afterTool(event, result)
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
            val config = worktrees.config(root, worktrees.session(root, sessionId).read())
            val notes = GitHooks.notes(root, config)
            val target = CheckTarget.Commits("HEAD^!")
            val message =
                if (config.hookEnabled("commit")) Checks.commit.runSafely(root, config, target) else CheckResult()
            val files = Git.commitFiles(root, "HEAD")
            val tests =
                if (config.hookEnabled("tests")) {
                    tests.runSafely(root, config, target).blocking() + weakened(root, config, "HEAD^", files)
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
            val tested = Scanner(root, config).files.scanned(relative)
            val scan =
                if (tested.isNotEmpty() && config.hookEnabled("tests")) {
                    tests.runSafely(root, config, CheckTarget.Files(tested.map { Path.of(it) })).blocking()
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

        private fun CheckResult.withAdvice(advice: String): CheckResult =
            if (violations.isEmpty()) this else copy(notes = notes + advice)
    }

    private companion object {
        private val SHELLS = setOf("bash", "powershell")
    }
}
