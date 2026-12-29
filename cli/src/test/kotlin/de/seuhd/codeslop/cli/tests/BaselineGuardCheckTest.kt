package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.valuesIn
import de.seuhd.codeslop.cli.support.words
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/** The comparison that [BaselineGuard] makes in a directory without Git, where no file counts as renamed. */
class BaselineGuardCheckTest {
    @TempDir
    lateinit var work: Path

    private val root by lazy { work.toRealPath() }

    private fun write(
        path: String,
        text: String
    ) {
        Files.createDirectories(root.resolve(path).parent)
        Files.writeString(root.resolve(path), text)
    }

    private fun guard(config: Config = Config.EMPTY) = BaselineGuard(root, config)

    @Test
    fun `finds a raised count and a moved baseline, and names the commit and the path to restore`() {
        write("code-slop.toml", "[tests]\nbaseline = \"ci/baseline.csv\"\n")
        write("ci/baseline.csv", "rule,file,count\nfixed-wait,src/a_test.go,3\n")
        val base =
            BaselineGuard.State(
                "0123456789abcdef",
                Baseline.DEFAULT_PATH,
                "rule,file,count\nfixed-wait,src/a_test.go,1\n"
            )

        val result = guard().check(base, "HEAD")

        assertThat(result.issues.map { it.path to it.kind }).containsExactly(
            "code-slop.toml" to "moved-baseline",
            "ci/baseline.csv" to "raised-baseline-count"
        )
        assertThat(result.issues.first().message).contains("ci/baseline.csv")
        assertThat(
            result.issues
                .last()
                .message
                .words()
        ).contains("3", "fixed-wait", "src/a_test.go", "2", "HEAD")
        assertThat(OutputRows.kinds(result.notes.joinToString("\n")))
            .containsExactly("advice", "suppression-comment-example")
        assertThat(result.notes.first().words())
            .containsSequence("git", "checkout", "0123456789ab", "--", Baseline.DEFAULT_PATH)
            .containsSubsequence("[tests]", "baseline", Baseline.DEFAULT_PATH)
            .noneMatch { "0123456789abc" in it }
        // code-slop: allow fragile-test ADR 005 defines the form of the suppression comment
        assertThat(result.notes.last()).contains("// code-slop: allow fixed-wait <reason>")
    }

    @Test
    fun `gives no command and no setting to restore when a baseline without a commit rose in place`() {
        write(Baseline.DEFAULT_PATH, "rule,file,count\nneverfail-test,deploy.bats,3\n")
        val base =
            BaselineGuard.State(null, Baseline.DEFAULT_PATH, "rule,file,count\nneverfail-test,deploy.bats,1\n")

        val result = guard().check(base, "start")

        assertThat(result.issues.map { it.path to it.kind })
            .containsExactly(Baseline.DEFAULT_PATH to "raised-baseline-count")
        assertThat(
            result.issues
                .single()
                .message
                .words()
        ).contains("3", "neverfail-test", "deploy.bats", "2", "start")
        assertThat(valuesIn(result.notes.first(), "start", Baseline.DEFAULT_PATH, "git checkout", "[tests] baseline"))
            .containsExactlyInAnyOrder("start", Baseline.DEFAULT_PATH)
        // code-slop: allow fragile-test ADR 005 defines the form of the suppression comment
        assertThat(
            result.notes.drop(1)
        ).singleElement().asString().contains("# code-slop: allow neverfail-test <reason>")
    }

    @Test
    fun `passes a lower count, a removed entry, and a deleted baseline without notes`() {
        val base =
            BaselineGuard.State(
                null,
                Baseline.DEFAULT_PATH,
                "rule,file,count\nfixed-wait,a.kt,2\nneverfail-test,a.kt,1\n"
            )
        write(Baseline.DEFAULT_PATH, "rule,file,count\nfixed-wait,a.kt,1\n")

        val lowered = guard().check(base, "HEAD")
        Files.delete(root.resolve(Baseline.DEFAULT_PATH))
        val deleted = guard().check(base, "HEAD")

        assertThat(listOf(lowered, deleted)).allSatisfy {
            assertThat(it.issues).isEmpty()
            assertThat(it.notes).isEmpty()
        }
    }

    @Test
    fun `passes every entry against a base before the adoption of code-slop`() {
        write("ci/baseline.csv", "rule,file,count\nfixed-wait,a.kt,3\n")
        write("code-slop.toml", "[tests]\nbaseline = \"ci/baseline.csv\"\n")

        val result = guard().check(BaselineGuard.State("0123456789abcdef", "ci/baseline.csv", null, false), "HEAD")

        assertThat(result.issues).isEmpty()
        assertThat(result.notes).isEmpty()
    }

    @Test
    fun `names a base that set up code-slop without a baseline, and gives no command to restore a baseline`() {
        write(Baseline.DEFAULT_PATH, "rule,file,count\nfixed-wait,a.kt,1\n")

        val result = guard().check(BaselineGuard.State("0123456789abcdef", Baseline.DEFAULT_PATH, null), "HEAD")

        val advice =
            valuesIn(
                result.notes.first(),
                "HEAD",
                Baseline.DEFAULT_PATH,
                "git checkout",
                "0123456789ab",
                "[tests] baseline"
            )

        assertThat(result.issues.map { it.path to it.kind })
            .containsExactly(Baseline.DEFAULT_PATH to "raised-baseline-count")
        assertThat(valuesIn(result.issues.single().message, "1", "HEAD", Baseline.DEFAULT_PATH))
            .containsExactlyInAnyOrder("1", "1", "HEAD", Baseline.DEFAULT_PATH)
        assertThat(advice).containsExactlyInAnyOrder("HEAD", Baseline.DEFAULT_PATH)
    }

    @Test
    fun `counts a baseline and a configuration file of the working tree as set up, and a vendored copy alone not`() {
        assertThat(guard().working().adopted).isFalse()
        write(".claude/code-slop/rules/tests.toml", "")
        assertThat(guard().working().adopted).isFalse()
        write("code-slop.toml", "[install]\nplugin-dir = \".claude/code-slop\"\n")
        assertThat(guard().working().adopted).isTrue()
        Files.delete(root.resolve("code-slop.toml"))
        write(Baseline.DEFAULT_PATH, "rule,file,count\n")
        assertThat(guard().working().adopted).isTrue()
    }

    @Test
    fun `counts everything in the working tree as a raise without a base`() {
        write(Baseline.DEFAULT_PATH, "rule,file,count\nfixed-wait,a.kt,1\n")

        val result = guard().check(null, "HEAD")

        assertThat(
            result.issues
        ).singleElement().satisfies({ assertThat(it.message).contains("fixed-wait", "a.kt") })
    }

    @Test
    fun `reads the path of the baseline from the configuration on disk, or from the given one when that is broken`() {
        val given = Config(mapOf("tests" to mapOf("baseline" to "given.csv")))
        write("code-slop.toml", "[tests]\nbaseline = \"disk.csv\"\n")
        write("disk.csv", "rule,file,count\nfixed-wait,a.kt,1\n")

        val disk = guard(given).working()
        write("code-slop.toml", "[tests\n")
        val broken = guard(given).working()
        val default = guard().working()

        assertThat(disk).isEqualTo(BaselineGuard.State(null, "disk.csv", "rule,file,count\nfixed-wait,a.kt,1\n"))
        assertThat(broken).isEqualTo(BaselineGuard.State(null, "given.csv", null))
        assertThat(default.path).isEqualTo(Baseline.DEFAULT_PATH)
    }

    @Test
    fun `does not read a baseline at a path outside the root`() {
        Files.writeString(work.resolve("outside.csv"), "fixed-wait,a.kt,1\n")
        write("repo/code-slop.toml", "[tests]\nbaseline = \"../outside.csv\"\n")

        val state = BaselineGuard(root.resolve("repo"), Config.EMPTY).working()

        assertThat(state.path).isEqualTo("../outside.csv")
        assertThat(state.text).isNull()
    }

    @Test
    fun `concerns the baseline of the revision, the baseline of the working tree, and the configuration files`() {
        val repository = Repository(work.resolve("git"))
        repository.write("code-slop.toml", "[tests]\nbaseline = \"old.csv\"\n")
        repository.commit()
        repository.write("code-slop.toml", "[tests]\nbaseline = \"new.csv\"\n")
        val changed = BaselineGuard(repository.root, Config.EMPTY)
        val paths = listOf("old.csv", "new.csv", ".code-slop.toml", Baseline.DEFAULT_PATH, "src/a.kt")

        assertThat(paths.filter { changed.concerns(listOf("src/b.kt", it), "HEAD") })
            .containsExactly("old.csv", "new.csv", ".code-slop.toml")
    }

    @Test
    fun `has no baseline at a revision outside a Git working tree`() {
        assertThat(guard().at("HEAD")).isNull()
    }

    @Test
    fun `blocks a working tree with two configuration files and one that is not TOML`() {
        write("code-slop.toml", "[tests]\n")
        write("config/code-slop.toml", "[tests]\n")

        val two = guard().check(null, "HEAD")
        Files.delete(root.resolve("code-slop.toml"))
        write("config/code-slop.toml", "[tests\n")
        val broken = guard().check(null, "HEAD")

        assertThat((two.issues + broken.issues).map { it.path to it.kind }).containsExactly(
            "code-slop.toml" to "invalid-configuration",
            "config/code-slop.toml" to "invalid-configuration"
        )
        assertThat(listOf(two, broken).map { it.exitCode }).containsOnly(CheckResult.EXIT_ISSUES)
        assertThat(two.issues.map { it.message.words() }).satisfiesExactly(
            { assertThat(it).containsSubsequence("2", "code-slop.toml", "config/code-slop.toml") }
        )
        assertThat(broken.issues.single().message).contains("TOML")
        assertThat(two.notes + broken.notes).isEmpty()
    }

    @Test
    fun `names the loosened configuration file and the base, and gives no command when the base lacks the file`() {
        write("code-slop.toml", "[hook]\ntests = false\n")

        val result = guard().check(BaselineGuard.State("0123456789abcdef", Baseline.DEFAULT_PATH, null), "HEAD")

        assertThat(result.issues.map { it.path to it.kind })
            .containsExactly("code-slop.toml" to "loosened-configuration")
        assertThat(result.issues.single().message).contains("HEAD", "[hook] tests = false")
        assertThat(OutputRows.kinds(result.notes.joinToString("\n"))).containsExactly("advice")
        assertThat(valuesIn(result.notes.single(), "code-slop.toml", "HEAD", "git checkout", "0123456789ab"))
            .containsExactlyInAnyOrder("code-slop.toml", "HEAD")
    }
}
