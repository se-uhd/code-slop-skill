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
import de.seuhd.codeslop.cli.util.RepositoryPaths
import java.nio.file.Path

/**
 * Sends a hook event from Claude Code, Codex, or pi to the checks. A commit goes to the commit message check and the
 * test scanner, an edited file to the checks for its file type, and a posted text to the writing rules. The end of a
 * turn checks the touched files (ADR 010). A subagent call goes to the [Witness] of review records, and a shell command
 * or an edit tool to the push guard of the [ReviewHooks] (ADR 016). A prompt records the baseline (ADR 012) and the
 * HEAD of each worktree. With [session], it runs only the session checks of [SessionHook], such as the checks of briefs
 * and reports.
 */
class Dispatcher(
    project: Path?,
    private val tests: Check = TestScanCheck(),
    private val texts: TextRules = TextRules.bundled,
    private val session: Boolean = false,
    private val witness: Witness = Witness()
) {
    private val worktrees = Worktrees(project)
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
                val decision = reviews.beforeTool(event)
                if (decision is TextGuard.Decision.Deny) {
                    HookOutput.beforeTool(decision)
                } else {
                    val post = beforeTool(event.also(::witness))
                    when {
                        decision == null -> post?.let(HookOutput::beforeTool) ?: HookOutput(CheckResult.EXIT_CLEAN)
                        post is TextGuard.Decision.Deny -> HookOutput.beforeTool(post)
                        else -> HookOutput.beforeTool(decision)
                    }
                }
            }

            else -> {
                postToolUse(event.also(::witness))
            }
        }

    // ADR-016 the witness records where the push guard applies to the turn
    private fun witness(event: HookEvent) {
        val root = worktrees.of(event.cwd)
        if (root != null && witness.concerns(event)) {
            val session = worktrees.session(root, event.sessionId)
            if (ReviewHooks.guarded(root, session.read())) witness.record(event, session)
        }
    }

    private fun beforeTool(event: HookEvent): TextGuard.Decision? {
        val root = worktrees.of(event.cwd)
        val session = root?.let { worktrees.session(it, event.sessionId) }
        val config = if (root == null || session == null) Config.EMPTY else session.read().config(root)
        val posts = if (config.bool("hook.posts") == true) posts(event, config) else Found()
        if (root == null || session == null || posts.isEmpty()) return null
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
        val unreadable = posts.unreadable
        return guard.decide(SessionText.POST, hashed, findings, event.client, event.toolUseId, unreadable, event.canAsk)
    }

    private fun posts(
        event: HookEvent,
        config: Config
    ): Found =
        if (event.tool in ShellGuard.SHELLS) {
            event.command?.let { Posts.ofCommand(it, event.cwd) } ?: Found()
        } else {
            Found(Posts.ofTool(event, PostTool.of(config)))
        }

    private fun prompt(event: HookEvent): HookOutput {
        (worktrees.of(event.cwd) ?: worktrees.project?.let(worktrees::of))?.let { root ->
            Session.prune(Session.stateDir(worktrees.commonDir(root)))
            val heads = Git.worktreeHeads(root)
            // ADR-016 the decision of the turn, made once before the lock, which every hook of the turn reads from the
            // record. The mark comes before the start of the watch, which throws on a value of the wrong type
            val file = ReviewRequirement.committedFile(root, "HEAD")
            val baseline = runCatching { BaselineGuard(root, file.config(root)).working() }.getOrNull()
            val guarded = ReviewHooks.applies(root, file)
            val session = worktrees.session(root, event.sessionId)
            val record =
                session.start { record ->
                    record.started(root, heads, guarded, file).copy(
                        heads = heads,
                        baselines = baseline?.let { mapOf(root.toString() to it) }.orEmpty(),
                        refusals = record.refusals - SessionText.POST.key,
                        decisions = emptyMap()
                    )
                }
            session.mark(guarded)
            reviews.started(root, record.config(root), guarded)
        }
        return HookOutput(CheckResult.EXIT_CLEAN)
    }

    private fun postToolUse(event: HookEvent): HookOutput {
        val result =
            if (event.tool in ShellGuard.SHELLS) {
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
        val config = worktrees.session(root, sessionId).read().config(root)
        val notes = GitHooks.notes(root, config)
        val target = CheckTarget.Commits("HEAD^!")
        val message = if (config.hookEnabled("commit")) Checks.commit.runSafely(root, config, target) else CheckResult()
        val files = Git.commitFiles(root, "HEAD")
        val on = config.hookEnabled("tests")
        val scan = if (on) tests.runSafely(root, config, target) else CheckResult()
        val weakenings = if (on) weakening(root, config, "HEAD^", files) else CheckResult()
        val findings = (scan + weakenings).copy(failures = emptyList())
        val allow = ExemptionExample(config).directive()
        // ADR-005 an exemption comment covers a finding of a rule, but a comment cannot help the scan read a file
        val unread = UNREADABLE_ADVICE.takeIf { scan.failures.any { it.endsWith(": ${Scanner.UNREADABLE}") } }
        return CheckResult(notes = notes) +
            message.withAdvice("Rewrite the message with git commit --amend before the commit leaves this clone.") +
            findings.withAdvice("Fix the tests and amend the commit, or allow a justified case: $allow.") +
            CheckResult(failures = scan.failures + weakenings.failures).blocking().withAdvice(unread) +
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

    private fun CheckResult.withAdvice(advice: String?): CheckResult =
        if (violations.isEmpty() || advice == null) this else copy(notes = notes + advice)

    private companion object {
        private const val UNREADABLE_ADVICE =
            "The test scan reads only a regular file of the working tree with at most " +
                "${RepositoryPaths.MAX_FILE_SIZE} bytes that code-slop may open. Make each test file that it cannot " +
                "read such a file and amend the commit, or leave the file out of the scan with a glob of " +
                "[tests] exclude."
    }
}
