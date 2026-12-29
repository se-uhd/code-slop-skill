package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.finish
import de.seuhd.codeslop.cli.support.words
import de.seuhd.codeslop.cli.tests.BaselineCommands
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

/**
 * The check of `check-baseline` (ADR 008) against a change that raises the baseline or moves it to
 * another path. `check-files`
 * checks an edit of the baseline or of a configuration file, `check-changed-files` the working tree, and
 * `scan-commit-tests` a commit, each against HEAD or the parent of the commit. The check lets other changes pass,
 * such as a deletion.
 */
class BaselineGuardTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work.resolve("repo")) }
    private val test = "src/test/kotlin/CartTest.kt"
    private val renamed = "src/test/kotlin/BasketTest.kt"
    private val baseline = "code-slop-baseline.csv"
    private val moved = "ci/baseline.csv"

    private fun entries(vararg entries: String): String =
        "rule,file,count\n" + entries.joinToString("") { it.replace(' ', ',') + "\n" }

    private fun start(config: String? = null) {
        repository.write(test, "class CartTest\n")
        repository.write(baseline, entries("fixed-wait $test 1"))
        config?.let { repository.write("code-slop.toml", it) }
        repository.commit()
    }

    private fun edit(path: String): CheckResult =
        FileChecks(repository.root).check(listOf(repository.root.resolve(path)), null)

    private fun changed(): String = ChangedFiles(repository.root).check(null).issues.joinToString("\n")

    private fun commit(revision: String = "HEAD"): String =
        CommitScan(repository.root).check(revision).issues.joinToString("\n")

    private fun shell(command: String) {
        val ended = ProcessBuilder("sh", "-c", command).directory(repository.root.toFile()).finish(TIMEOUT)
        check(ended.code == 0) { "sh -c $command failed: ${ended.output}${ended.error}" }
    }

    @Test
    fun `reports a raise in the check of its commit, also with --no-verify and in the first of two commits`() {
        start()
        repository.write(baseline, entries("fixed-wait $test 1", "neverfail-test $test 1"))
        repository.commit()
        repository.write("README.md", "x\n")
        repository.commit()

        assertThat(commit("HEAD^")).contains("$baseline: [$RAISED]", "neverfail-test")
        assertThat(commit()).doesNotContain(*GUARD)
    }

    @Test
    fun `reads each entry of a committed baseline with CRLF line ends`() {
        val text = entries("fixed-wait $test 1", "neverfail-test $test 1").replace("\n", "\r\n")
        start()
        repository.write(baseline, text)
        repository.commit()

        val same = changed()
        repository.write(baseline, text.replace("neverfail-test,$test,1", "neverfail-test,$test,2"))

        assertThat(same).isEmpty()
        assertThat(changed()).contains("$baseline: [$RAISED]", "neverfail-test")
    }

    @Test
    fun `passes the commit that adopts code-slop with its first baseline`() {
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write("config/code-slop.toml", "[tests]\nbaseline = \".claude/code-slop/baseline.csv\"\n")
        repository.write(".claude/code-slop/baseline.csv", entries("fixed-wait $test 2"))
        repository.commit()

        assertThat(commit()).doesNotContain(*GUARD)
    }

    @ParameterizedTest
    @ValueSource(strings = ["[hook]\ntests = false\n", "[hook]\nstop = false\n"])
    fun `reports a committed raise with a configuration of the same commit that turns the hooks off`(config: String) {
        start()
        repository.write("code-slop.toml", config)
        repository.write(baseline, entries("fixed-wait $test 2"))
        repository.commit()

        assertThat(commit()).contains("$baseline: [$RAISED]")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "printf 'neverfail-test,src/test/kotlin/CartTest.kt,1\\n' >> code-slop-baseline.csv",
            "sed -i.bak 's/1$/2/' code-slop-baseline.csv"
        ]
    )
    fun `reports a raise of the baseline through the shell at the end of a turn`(command: String) {
        start()
        shell(command)

        assertThat(changed()).contains("$baseline: [$RAISED]")
    }

    @Test
    fun `reports a move of the baseline in the configuration in an edit, at the end of a turn, and in a commit`() {
        start()
        repository.write("code-slop.toml", "[tests]\nbaseline = \"$moved\"\n")
        repository.write(moved, entries("fixed-wait $test 1"))

        val edited = edit("code-slop.toml")
        val turn = changed()
        repository.commit()

        assertThat(edited.exitCode).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(listOf(edited.issues.joinToString(), turn, commit())).allSatisfy {
            assertThat(it).contains("[moved-baseline]", moved)
        }
    }

    @Test
    fun `reports an edit of the configuration that checks less`() {
        start("[suppressions]\nafter = ['ADR-\\d{3} ']\n")
        repository.write(
            "code-slop.toml",
            "[rules.neverfail-test]\nenabled = false\nreason = \"the old tests\"\n"
        )

        val result = edit("code-slop.toml")

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(result.issues.map { it.path to it.kind }).containsOnly("code-slop.toml" to "loosened-configuration")
        assertThat(result.issues.map { it.message.words() }).satisfiesExactly(
            { assertThat(it).containsSequence("off", "neverfail-test") },
            { assertThat(it).containsSequence("[suppressions]", "after") }
        )
        assertThat(OutputRows.placesAndKinds(result.notes.joinToString("\n"))).containsExactly(null to "advice")
        assertThat(result.notes.single()).contains("-- code-slop.toml")
    }

    @Test
    fun `reports a second configuration file at the end of a turn`() {
        start("[suppressions]\nafter = ['ADR-\\d{3} ']\n")
        repository.write("config/code-slop.toml", "[tests]\n")

        assertThat(changed()).contains("[invalid-configuration]", "code-slop.toml", "config/code-slop.toml")
    }

    @Test
    fun `lets a deletion of the baseline through the shell pass, which makes the scan stricter`() {
        start()
        shell("git rm -q $baseline")

        assertThat(changed()).doesNotContain(*GUARD)
    }

    @Test
    fun `reports a deletion of the baseline that names another path through the shell`() {
        start()
        shell("mkdir -p ci && git mv $baseline $moved && printf '[tests]\\nbaseline = \"$moved\"\\n' > code-slop.toml")

        assertThat(changed()).contains("code-slop.toml: [moved-baseline]", baseline, moved)
    }

    @Test
    fun `reports an edit of the baseline that adds an entry`() {
        start()
        repository.write(baseline, entries("fixed-wait $test 1", "neverfail-test $test 1"))

        val result = edit(baseline)

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(result.issues.joinToString()).contains("$baseline: [$RAISED]", "neverfail-test")
    }

    @Test
    fun `reports the edit and the commit of a first baseline after a commit that set up code-slop without one`() {
        repository.write(test, "class CartTest\n")
        repository.write("code-slop.toml", "[tests]\n")
        repository.commit()
        repository.write(baseline, entries("fixed-wait $test 2"))

        val edited = edit(baseline).issues.joinToString()
        repository.commit()

        assertThat(listOf(edited, commit())).allMatch { "$baseline: [$RAISED]" in it }
    }

    @Test
    fun `lets a renamed test keep the count of its baseline entry, and reports a raise of it`() {
        start()
        repository.git("mv", test, renamed)
        repository.write(baseline, entries("fixed-wait $renamed 1"))

        val kept = edit(baseline)
        val turn = changed()
        repository.write(baseline, entries("fixed-wait $renamed 2"))
        val raised = edit(baseline)

        assertThat(kept).isEqualTo(CheckResult())
        assertThat(turn).doesNotContain(*GUARD)
        assertThat(raised.issues.joinToString()).contains("$baseline: [$RAISED]", renamed)
    }

    @Test
    fun `lets a change lower a count and remove an entry`() {
        repository.write(test, "class CartTest\n")
        repository.write(baseline, entries("fixed-wait $test 2", "neverfail-test $test 1"))
        repository.commit()
        repository.write(baseline, entries("fixed-wait $test 1"))

        val edited = edit(baseline)
        repository.commit()

        assertThat(edited).isEqualTo(CheckResult())
        assertThat(commit()).doesNotContain(*GUARD)
    }

    @Test
    fun `names the suppression comment in the form of the repository when it reports a raise`() {
        start("[suppressions]\nafter = ['ADR-\\d{3} ']\n")
        repository.write(baseline, entries("fixed-wait $test 2"))

        val notes = ChangedFiles(repository.root).check(null).notes.joinToString()

        // code-slop: allow fragile-test ADR 005 defines the form of the suppression comment after a pattern
        assertThat(notes).contains("// ADR-NNN code-slop: allow fixed-wait <reason>")
    }

    @Test
    fun `reports the upgrade commit that converts a TSV baseline as a move and a raise, since it reads TSV as CSV`() {
        repository.write(test, "class CartTest\n")
        repository.write("code-slop.toml", "[tests]\nbaseline = \"ci/baseline.tsv\"\n")
        repository.write("ci/baseline.tsv", "# baseline\nfixed-wait\t$test\t3\n")
        repository.commit()
        val base = repository.git("rev-parse", "HEAD")
        Files.delete(repository.root.resolve("ci/baseline.tsv"))
        repository.write("ci/baseline.csv", entries("fixed-wait $test 3"))
        repository.write("code-slop.toml", "[tests]\nbaseline = \"ci/baseline.csv\"\n")

        val turn = changed()
        repository.commit()

        assertThat(listOf(turn, commit())).allSatisfy {
            assertThat(it).contains("code-slop.toml: [moved-baseline]", "ci/baseline.csv: [$RAISED]", "fixed-wait")
        }
        assertThat(ci(base)).isEqualTo(CheckResult.EXIT_ISSUES)
    }

    private fun ci(base: String): Int {
        val silent = PrintStream(ByteArrayOutputStream())
        return BaselineCommands(repository.root, Config.load(repository.root), silent, silent).checkBaseline(base)
    }

    @Test
    fun `fails a raise in the guard of CI against the base, as the check of the commit does`() {
        start()
        val base = repository.git("rev-parse", "HEAD")
        repository.write(baseline, entries("fixed-wait $test 2"))
        repository.commit()
        val silent = PrintStream(ByteArrayOutputStream())

        val ci = BaselineCommands(repository.root, Config.EMPTY, silent, silent).checkBaseline(base)

        assertThat(ci).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(commit()).contains("$baseline: [$RAISED]", "fixed-wait")
    }

    private companion object {
        const val TIMEOUT = 60L
        const val RAISED = "raised-baseline-count"
        val GUARD =
            listOf(RAISED, "moved-baseline", "loosened-configuration", "invalid-configuration")
                .map { "[$it]" }
                .toTypedArray()
    }
}
