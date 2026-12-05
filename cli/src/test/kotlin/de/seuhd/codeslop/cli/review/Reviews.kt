package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.hook.Session
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Files
import java.nio.file.Path

/**
 * A repository with `[review] required = true` for the tests of the review records, with the reports, the witness of
 * a session, and the records of reviews. The reports and the remotes lie outside the repository.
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

    /** A report with the findings `id severity place state`, such as `F1 major src/app.sh:1 open`. */
    fun report(
        name: String,
        vararg findings: String
    ): String {
        val body =
            findings.joinToString("\n") { line ->
                val (id, severity, rest) = line.split(' ', limit = 3)
                val (place, state) = rest.split(' ', limit = 2)
                "### $id. A defect at $place\n\n- Severity: $severity\n- Files: `$place`\n- Status: $state\n"
            }
        val file = work.resolve("reports/$name.md")
        Files.createDirectories(file.parent)
        Files.writeString(
            file,
            "# Review\n\n## 1. Scope\n\nComplete.\n\n## 3. Findings\n\n$body\n## 4. Checks\n\nNone.\n"
        )
        return file.toString()
    }

    /** Records an unwitnessed review of [base] to [head] with the findings of [report]. */
    fun record(
        base: String,
        head: String,
        kind: String = ReviewRecord.FULL,
        report: String = report("r-${base.take(7)}-${head.take(7)}"),
        previous: String? = null,
        env: Map<String, String> = emptyMap()
    ): Recorder.Outcome = Recorder(root, env).record(RecordWriter.Review(report, base, head, kind, previous))

    /** Stores the [subagents] in the record of the session [id] of the hooks. */
    fun witness(
        id: String,
        vararg subagents: Subagent
    ) {
        val dir = Session.stateDir(Git.commonDir(root)!!)
        Session(dir, id).update { it.copy(subagents = it.subagents + subagents) }
    }

    /** A subagent of the session that ended with a result, in [role] for the commits [names]. */
    fun subagent(
        call: String,
        roles: Map<String, String>,
        names: List<String>,
        confirmed: Int? = null,
        states: Map<String, String>? = null,
        added: Int? = null
    ): Subagent =
        Subagent(
            call = call,
            agent = "agent-$call",
            brief = "b-$call",
            roles = roles,
            names = names.map { it.take(SHORT) },
            start = "2026-12-05T10:00:00Z",
            end = "2026-12-05T10:12:30Z",
            result = "r-$call",
            confirmed = confirmed,
            refuted = confirmed?.let { 0 },
            states = states,
            added = added,
            tokens = 1000
        )

    /** A bare repository outside the work directory of the repository, as the remote `origin`. */
    fun remote(): Path {
        val bare = work.resolve("remote.git")
        Files.createDirectories(bare)
        Repository.bare(bare)
        repository.git("remote", "add", "origin", bare.toString())
        return bare
    }

    private companion object {
        const val SHORT = 9
    }
}
