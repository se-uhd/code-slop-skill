package de.seuhd.codeslop.cli.support

import de.seuhd.codeslop.cli.Cli
import de.seuhd.codeslop.cli.Terminal
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Path

/**
 * The calls of `record-changed-files` and `check-changed-files` through the command line, in a repository with one
 * commit, and the files and rows of their tests.
 */
open class RecordedSession {
    @TempDir
    protected lateinit var work: Path

    protected val repository by lazy {
        Repository(work.resolve("repo")).apply {
            write("README.md", "x\n")
            commit()
        }
    }
    protected val own = "src/test/kotlin/OwnTest.kt"
    protected val other = "src/test/kotlin/OtherTest.kt"
    protected val baseline = "code-slop-baseline.csv"
    protected val otherHeading = "code-slop" to "issues-outside-the-session"
    protected val blockHeading = "code-slop" to "blocking-issues"
    protected val remainingHeading = "code-slop" to "remaining-issues"
    protected val deleted = "deleted-test-file"

    // ADR-017 the exit code of a call, its stdout, and the place and the kind of each row on stderr
    protected data class Run(
        val code: Int,
        val out: String,
        val rows: List<Pair<String?, String>>
    )

    // ADR-017 the exit code of a call, its stdout, and its stderr
    protected fun printed(
        args: List<String>,
        dir: Path = repository.root
    ): Triple<Int, String, String> {
        val [out, err] = ByteArrayOutputStream() to ByteArrayOutputStream()
        val terminal = Terminal(PrintStream(out), PrintStream(err), dir, ByteArrayInputStream(ByteArray(0)))
        val code = Cli(terminal).run(args)
        return Triple(code, out.toString(), err.toString())
    }

    protected fun run(
        vararg args: String,
        dir: Path = repository.root
    ): Run {
        val [code, out, err] = printed(args.toList(), dir)
        return Run(code, out, OutputRows.placesAndKinds(err))
    }

    protected fun start(
        session: String = "s-1",
        dir: Path = repository.root
    ): Run = run("record-changed-files", "--session", session, dir = dir)

    protected fun endTurn(
        session: String = "s-1",
        dir: Path = repository.root
    ): Run = run("check-changed-files", "--session", session, dir = dir)

    protected fun sleepy(vararg sleeps: Int): String =
        "import org.junit.jupiter.api.Test\n\nclass SleepyTest {\n" +
            sleeps.joinToString("") { "    @Test\n    fun t$it() {\n        Thread.sleep($it)\n    }\n" } + "}\n"

    protected fun entry(count: Int): String = "rule,file,count\nfixed-wait,$own,$count\n"
}
