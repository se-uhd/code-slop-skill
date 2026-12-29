package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.finish
import de.seuhd.codeslop.cli.support.isolatedGit
import java.nio.file.Files
import java.nio.file.Path

/** The rule categories in the [lines] of a review plan. */
fun categories(lines: List<String>): List<String> =
    lines.single { it.startsWith("categories: ") }.removePrefix("categories: ").split(", ")

/**
 * A repository with `[review] required = true` for the review record tests, with reports and review records. The
 * reports and the remotes are outside the repository.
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

    /**
     * Commits each of [texts] in turn as [path] on the current branch with one `git fast-import`, resets the working
     * tree to the last of them, and returns the commits, oldest first.
     */
    fun commits(
        path: String,
        texts: List<String>
    ): List<String> {
        val branch = repository.git("symbolic-ref", "HEAD")
        val stream =
            buildString {
                texts.forEachIndexed { index, text ->
                    val message = "feat: change $path ${index + 1}\n\n- Change $path\n"
                    append("commit $branch\ncommitter Test <test@example.org> ${EPOCH + index} +0000\n")
                    append("data ${message.toByteArray().size}\n$message")
                    if (index == 0) append("from ${head()}\n")
                    append("M 100644 inline $path\ndata ${text.toByteArray().size}\n$text\n")
                }
            }
        val fastImport = isolatedGit(root, listOf("fast-import", "--quiet")).redirectErrorStream(true)
        val ended = fastImport.finish(TIMEOUT, stream)
        check(ended.code == 0) { "git fast-import: ${ended.output}" }
        repository.git("reset", "-q", "--hard")
        return repository.git("rev-list", "--reverse", "-n", texts.size.toString(), "HEAD").lines()
    }

    fun head(): String = repository.git("rev-parse", "HEAD")

    fun tree(revision: String): String = repository.git("rev-parse", "$revision^{tree}")

    /**
     * A report of a complete review with findings in the form `id severity place state`, such as
     * `I1 major src/app.sh:1 open`. The line `Categories:` of finding `I<n>` holds the reviewer ID `robustness-<n>`,
     * or the ID after ` @`, as in `I2 minor a.sh:1 open @security-1`. [planned] adds the target of the review.
     */
    fun report(
        name: String,
        vararg issues: String
    ): String {
        val body =
            issues.joinToString("\n") { line ->
                val [id, severity, rest] = line.split(' ', limit = 3)
                val [place, stated] = rest.split(' ', limit = 2)
                val state = stated.substringBefore(" @")
                val category = stated.substringAfter(" @", "robustness-${id.removePrefix("I")}")
                "### $id. A defect at $place\n\n- Severity: $severity\n- Files: `$place`\n- Status: $state\n" +
                    "- Categories: $category\n- Verdict: confirmed as $severity\n"
            }
        val file = work.resolve("reports/$name.md")
        Files.createDirectories(file.parent)
        Files.writeString(
            file,
            "# Review\n\n## 1. Scope\n\n$SCOPE\n\n## 3. Issues\n\n$body\n## 4. Checks\n\nNone.\n"
        )
        return file.toString()
    }

    /** Writes the target of the plan of a review from [base] to [head] into [report], and returns [report]. */
    fun planned(
        report: String,
        base: String,
        head: String
    ): String {
        val file = Path.of(report)
        val target = ReviewRange(Trees(root), base, head).planned
        if (target != null && Files.exists(file)) {
            Files.writeString(file, Files.readString(file).replace(TARGET, "- Target: $target\n"))
        }
        return report
    }

    /** Records a review from [base] to [head] with the findings of [report], after [planned] adds its target. */
    fun record(
        base: String,
        head: String,
        kind: String = ReviewRecord.FULL,
        report: String = report("r-${base.take(7)}-${head.take(7)}"),
        previous: String? = null
    ): Recorder.Outcome =
        Recorder(root).record(RecordWriter.Review(planned(report, base, head), base, head, kind, previous))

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
        val ended = isolatedGit(dir, args.toList(), repository.date).redirectErrorStream(true).finish(TIMEOUT)
        check(ended.code == 0) { "git ${args.toList()}: ${ended.output}" }
    }

    private companion object {
        const val TIMEOUT = 60L
        const val EPOCH = 1_700_000_000L
        const val SCOPE =
            "- Status: complete\n- Target: none\n- Categories: functional-correctness, security, robustness, " +
                "maintainability, architecture, documentation, root-cause, tests"
        val TARGET = Regex("""- Target: .*\n""")
    }
}
