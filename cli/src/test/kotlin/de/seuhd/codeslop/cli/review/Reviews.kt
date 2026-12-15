package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.hook.Session
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.isolatedGit
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

/**
 * A repository with `[review] required = true` for the review record tests, with reports, a session witness, and
 * review records. The reports and the remotes are outside the repository.
 */
class Reviews(
    private val work: Path,
    config: String = "[review]\nrequired = true\n"
) {
    val repository = Repository(work.resolve("repo"))
    val root: Path = repository.root

    init {
        repository.write("code-slop.toml", config)
        repository.write("src/app.sh", "echo one\n")
        repository.commit("chore: start\n\n- Start the repository")
    }

    /** Writes [path] with [text] and commits it, and returns the commit. */
    fun commit(
        path: String,
        text: String,
        message: String = "feat: change $path"
    ): String {
        repository.write(path, text)
        repository.commit("$message\n\n- Change $path")
        return head()
    }

    fun head(): String = repository.git("rev-parse", "HEAD")

    fun tree(revision: String): String = repository.git("rev-parse", "$revision^{tree}")

    /**
     * A report with findings in the form `id severity place state`, such as `F1 major src/app.sh:1 open`. The `Areas:`
     * line of finding `F<n>` holds the reviewer ID `area-<n>`, or the ID after ` @`, as in
     * `F2 minor a.sh:1 open @new-1`.
     */
    fun report(
        name: String,
        vararg findings: String
    ): String {
        val body =
            findings.joinToString("\n") { line ->
                val (id, severity, rest) = line.split(' ', limit = 3)
                val (place, stated) = rest.split(' ', limit = 2)
                val state = stated.substringBefore(" @")
                val area = stated.substringAfter(" @", "area-${id.removePrefix("F")}")
                "### $id. A defect at $place\n\n- Severity: $severity\n- Files: `$place`\n- Status: $state\n" +
                    "- Areas: $area. Disproving pass: confirmed as $severity.\n"
            }
        val file = work.resolve("reports/$name.md")
        Files.createDirectories(file.parent)
        Files.writeString(
            file,
            "# Review\n\n## 1. Scope\n\nComplete.\n\n## 3. Findings\n\n$body\n## 4. Checks\n\nNone.\n"
        )
        return file.toString()
    }

    /** Records a review from [base] to [head] with the findings of [report], unwitnessed, in a pi session. */
    fun record(
        base: String,
        head: String,
        kind: String = ReviewRecord.FULL,
        report: String = report("r-${base.take(7)}-${head.take(7)}"),
        previous: String? = null,
        env: Map<String, String> = UNWITNESSED,
        run: String = RUN
    ): Recorder.Outcome = Recorder(root, env).record(RecordWriter.Review(report, base, head, kind, previous, run))

    /** The run of a review from [base] to [target] with the run ID [id], as the run line of a brief holds it. */
    fun run(
        base: String,
        target: String,
        id: String = RUN
    ): Briefs.Run = Briefs.Run(id, base, target)

    /** Stores the [subagents] in the hook session record [id]. */
    fun witness(
        id: String,
        vararg subagents: Subagent
    ) {
        val dir = Session.stateDir(Git.commonDir(root)!!)
        Session(dir, id).update { it.copy(subagents = it.subagents + subagents) }
    }

    /** A subagent of the session that ended with a result, in the [roles] of the [run], with its verdicts. */
    fun subagent(
        call: String,
        roles: Map<String, String>,
        run: Briefs.Run,
        verdicts: Map<String, String>? = null,
        states: Map<String, String>? = null,
        added: Map<String, String>? = null
    ): Subagent =
        Subagent(
            call = call,
            agent = "agent-$call",
            brief = "b-$call",
            roles = roles,
            run = run.copy(base = run.base.take(SHORT), target = run.target.take(SHORT)),
            start = "2026-12-05T10:00:00Z",
            end = "2026-12-05T10:12:30Z",
            result = "r-$call",
            verdicts = verdicts,
            states = states,
            added = added,
            tokens = 1000
        )

    /** A bare repository outside the working directory of the repository, as the remote `origin`. */
    fun remote(): Path {
        val bare = work.resolve("remote.git")
        Files.createDirectories(bare)
        Repository.bare(bare)
        repository.git("remote", "add", "origin", bare.toString())
        return bare
    }

    /**
     * A partial clone of the remote of [remote] in [dir] with [filter], and with an identity for commits. It fetches
     * after [change] of the remote, and then each fetch of a missing object fails and creates [fetched], as from a
     * remote out of reach.
     */
    fun partialClone(
        dir: Path,
        fetched: Path,
        filter: String = "blob:none",
        change: () -> Unit
    ): Path {
        val bare = work.resolve("remote.git")
        git(bare, "config", "uploadpack.allowFilter", "true")
        git(work, "clone", "-q", "--filter=$filter", "file://$bare", dir.toString())
        change()
        git(dir, "fetch", "-q", "origin")
        val script = Files.writeString(work.resolve("upload-pack"), "#!/bin/sh\ntouch '$fetched'\nexit 1\n")
        script.toFile().setExecutable(true)
        git(dir, "config", "remote.origin.uploadpack", script.toString())
        git(dir, "config", "user.name", "Test")
        git(dir, "config", "user.email", "test@example.org")
        return dir.toRealPath()
    }

    /** Runs Git in [dir] without the global and the system configuration, as [Repository] runs it. */
    fun git(
        dir: Path,
        vararg args: String
    ) {
        val process = isolatedGit(dir, args.toList()).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText()
        check(process.waitFor(TIMEOUT, TimeUnit.SECONDS) && process.exitValue() == 0) {
            "git ${args.toList()}: $output"
        }
    }

    companion object {
        /** The run ID of the reviews in these tests. */
        const val RUN = "20261205T100000Z"

        /** A pi session, which leaves its records unwitnessed. */
        val UNWITNESSED = mapOf(WitnessCheck.PI_SESSION to "p-1")

        /** The list of areas in the brief of a reviewer who checks all seven areas, as in a short review. */
        val ALL_AREAS: String = ReviewAreas.ALL.entries.joinToString { (key, title) -> "$key ($title)" }
        private const val SHORT = 9
        private const val TIMEOUT = 60L
    }
}
