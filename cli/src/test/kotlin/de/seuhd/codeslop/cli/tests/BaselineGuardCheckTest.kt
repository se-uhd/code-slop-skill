package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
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
        write("code-slop.toml", "[tests]\nbaseline = \"ci/baseline.tsv\"\n")
        write("ci/baseline.tsv", "# baseline\nfixed-sleep\tsrc/a_test.go\t3\n")
        val base = BaselineGuard.State("0123456789abcdef", Baseline.DEFAULT_PATH, "fixed-sleep\tsrc/a_test.go\t1\n")

        val result = guard().check(base, "HEAD")

        assertThat(result.violations.map { it.path }).containsExactly(Baseline.DEFAULT_PATH, "ci/baseline.tsv")
        assertThat(result.violations.first().message).contains("[change-weakens-test]", "ci/baseline.tsv")
        assertThat(
            result.violations.last().message
        ).contains("[change-weakens-test]", "fixed-sleep", "src/a_test.go", "2 more", "HEAD")
        assertThat(result.notes.first())
            .contains("git checkout 0123456789ab -- ${Baseline.DEFAULT_PATH}", "[tests] baseline")
            .doesNotContain("0123456789abc")
        assertThat(result.notes.drop(1)).singleElement().asString().contains("// code-slop: allow fixed-sleep <reason>")
    }

    @Test
    fun `does not name a commit or a path to restore when a baseline without a commit rose in place`() {
        write(Baseline.DEFAULT_PATH, "# baseline\nalways-passing-test\tdeploy.bats\t1\n")

        val result = guard().check(BaselineGuard.State(null, Baseline.DEFAULT_PATH, null), "start")

        assertThat(result.violations).singleElement().satisfies({
            assertThat(it.path).isEqualTo(Baseline.DEFAULT_PATH)
            assertThat(it.message).contains("always-passing-test", "deploy.bats", "1 more", "start")
        })
        assertThat(result.notes.first()).doesNotContain("git checkout", "[tests] baseline")
        assertThat(
            result.notes.drop(1)
        ).singleElement().asString().contains("# code-slop: allow always-passing-test <reason>")
    }

    @Test
    fun `passes a lower count, a removed entry, and a deleted baseline without notes`() {
        val base =
            BaselineGuard.State(
                null,
                Baseline.DEFAULT_PATH,
                "fixed-sleep\ta.kt\t2\nalways-passing-test\ta.kt\t1\n"
            )
        write(Baseline.DEFAULT_PATH, "# baseline\nfixed-sleep\ta.kt\t1\n")

        val lowered = guard().check(base, "HEAD")
        Files.delete(root.resolve(Baseline.DEFAULT_PATH))
        val deleted = guard().check(base, "HEAD")

        assertThat(listOf(lowered, deleted)).allSatisfy {
            assertThat(it.violations).isEmpty()
            assertThat(it.notes).isEmpty()
        }
    }

    @Test
    fun `passes every entry against a base before the adoption of code-slop`() {
        write(Baseline.DEFAULT_PATH, "# baseline\nfixed-sleep\ta.kt\t3\n")
        write("code-slop.toml", "[tests]\nbaseline = \"ci/baseline.tsv\"\n")

        val result = guard().check(BaselineGuard.State("0123456789abcdef", "ci/baseline.tsv", null, false), "HEAD")

        assertThat(result.violations).isEmpty()
        assertThat(result.notes).isEmpty()
    }

    @Test
    fun `names a base that set up code-slop without a baseline, and advises to delete the new baseline`() {
        write(Baseline.DEFAULT_PATH, "# baseline\nfixed-sleep\ta.kt\t1\n")

        val result = guard().check(BaselineGuard.State("0123456789abcdef", Baseline.DEFAULT_PATH, null), "HEAD")

        assertThat(result.violations).singleElement().satisfies({
            assertThat(it.message).contains("1 more than at HEAD, which set up code-slop without a baseline")
        })
        assertThat(result.notes.first()).contains("Delete ${Baseline.DEFAULT_PATH}").doesNotContain("Restore")
    }

    @Test
    fun `counts a baseline, a configuration file, and a vendored manifest of the working tree as set up`() {
        assertThat(guard().working().adopted).isFalse()
        write(".claude/code-slop/vendor.tsv", "")
        assertThat(guard().working().adopted).isTrue()
        Files.delete(root.resolve(".claude/code-slop/vendor.tsv"))
        write(Baseline.DEFAULT_PATH, "# baseline\n")
        assertThat(guard().working().adopted).isTrue()
    }

    @Test
    fun `counts everything in the working tree as a raise without a base`() {
        write(Baseline.DEFAULT_PATH, "# baseline\nfixed-sleep\ta.kt\t1\n")

        val result = guard().check(null, "HEAD")

        assertThat(
            result.violations
        ).singleElement().satisfies({ assertThat(it.message).contains("fixed-sleep", "a.kt") })
    }

    @Test
    fun `reads the path of the baseline from the configuration on disk, or from the given one when that is broken`() {
        val given = Config(mapOf("tests" to mapOf("baseline" to "given.tsv")))
        write("code-slop.toml", "[tests]\nbaseline = \"disk.tsv\"\n")
        write("disk.tsv", "fixed-sleep\ta.kt\t1\n")

        val disk = guard(given).working()
        write("code-slop.toml", "[tests\n")
        val broken = guard(given).working()
        val default = guard().working()

        assertThat(disk).isEqualTo(BaselineGuard.State(null, "disk.tsv", "fixed-sleep\ta.kt\t1\n"))
        assertThat(broken).isEqualTo(BaselineGuard.State(null, "given.tsv", null))
        assertThat(default.path).isEqualTo(Baseline.DEFAULT_PATH)
    }

    @Test
    fun `does not read a baseline at a path outside the root`() {
        Files.writeString(work.resolve("outside.tsv"), "fixed-sleep\ta.kt\t1\n")
        write("repo/code-slop.toml", "[tests]\nbaseline = \"../outside.tsv\"\n")

        val state = BaselineGuard(root.resolve("repo"), Config.EMPTY).working()

        assertThat(state.path).isEqualTo("../outside.tsv")
        assertThat(state.text).isNull()
    }

    @Test
    fun `concerns the baseline of the base, the baseline of the working tree, and the configuration files`() {
        val base = BaselineGuard.State(null, "old.tsv", null)

        assertThat(guard().concerns(listOf("src/a.kt", "old.tsv"), base)).isTrue()
        assertThat(guard().concerns(listOf(Baseline.DEFAULT_PATH), null)).isTrue()
        assertThat(guard().concerns(listOf(".code-slop.toml"), null)).isTrue()
        assertThat(guard().concerns(listOf("src/a.kt", "old.tsv"), null)).isFalse()
    }

    @Test
    fun `has no baseline at a revision outside a Git work tree`() {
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

        assertThat(two.violations).singleElement().satisfies({
            assertThat(it.path).isEqualTo("code-slop.toml")
            assertThat(
                it.message
            ).startsWith("[change-weakens-test]").contains("code-slop.toml and config/code-slop.toml")
        })
        assertThat(broken.violations).singleElement().satisfies({
            assertThat(it.path).isEqualTo("config/code-slop.toml")
            assertThat(it.message).startsWith("[change-weakens-test]").contains("TOML")
        })
        assertThat(two.notes + broken.notes).isEmpty()
    }

    @Test
    fun `names the commit to restore the configuration from after a loosening`() {
        write("code-slop.toml", "[hook]\ntests = false\n")

        val result = guard().check(BaselineGuard.State("0123456789abcdef", Baseline.DEFAULT_PATH, null), "HEAD")

        assertThat(result.violations).singleElement().satisfies({
            assertThat(it.message)
                .isEqualTo(
                    "[change-weakens-test] Against HEAD, the configuration turns off the hook with [hook] tests = " +
                        "false."
                )
        })
        assertThat(result.notes)
            .singleElement()
            .asString()
            .contains("Restore code-slop.toml as it was at HEAD")
            .doesNotContain("git checkout")
    }
}
