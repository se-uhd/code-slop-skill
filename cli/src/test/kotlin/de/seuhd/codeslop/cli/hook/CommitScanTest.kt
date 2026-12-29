package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.tests.SuppressionExample
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path

/**
 * `scan-commit-tests`, which the Git hook `post-commit` runs: the scan of the test files of a commit, the comparison
 * of its tests and its baseline with its parent, and the configuration of its parent.
 */
class CommitScanTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work.resolve("repo")) }
    private val sleepyTest = "src/test/kotlin/SleepyTest.kt"
    private val sleepy =
        "import org.junit.jupiter.api.Test\n\nclass SleepyTest {\n    @Test\n    fun x() {\n" +
            "        Thread.sleep(10)\n    }\n}\n"

    private fun check(): CheckResult = CommitScan(repository.root).check("HEAD")

    @Test
    fun `scans the test files of the first commit and advises the amend or a suppression comment`() {
        repository.write(sleepyTest, sleepy)
        repository.commit()

        val result = check()

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(result.issues.joinToString()).contains("$sleepyTest:6: [fixed-wait]")
        assertThat(
            OutputRows.kinds(result.notes.joinToString("\n"))
        ).containsExactly("suppression-comment-example", "advice")
        assertThat(result.notes.joinToString()).contains(SuppressionExample(Config.EMPTY).directive())
    }

    @ParameterizedTest
    @ValueSource(strings = ["src/test/kotlin/ÄpfelTest.kt", "src/test/kotlin/Quote\"Test.kt"])
    fun `scans the test files of a commit with a name that Git quotes`(path: String) {
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write(path, sleepy)
        repository.commit()

        assertThat(check().issues.joinToString()).contains("$path:6: [fixed-wait]")
    }

    @Test
    fun `names an exclusion instead of a suppression comment for a test file that the scan cannot read`() {
        val gone = "src/test/kotlin/GoneTest.kt"
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write(gone, "class GoneTest\n")
        repository.commit()
        Files.delete(repository.root.resolve(gone))

        val result = check()

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(
            OutputRows.placesAndKinds(result.issues.joinToString("\n"))
        ).containsExactly(gone to "unreadable-test-file")
        assertThat(OutputRows.kinds(result.notes.joinToString("\n"))).containsExactly("advice")
        assertThat(result.notes.joinToString())
            .contains("[tests] exclude")
            .doesNotContain(SuppressionExample(Config.EMPTY).directive())
    }

    @Test
    fun `names the test files of the commit that differ in the working tree, from which it reads them`() {
        val other = "src/test/kotlin/OtherTest.kt"
        repository.write("README.md", "x\n")
        repository.write("src/test/kotlin/EarlierTest.kt", "class EarlierTest\n")
        repository.commit()
        repository.write(sleepyTest, sleepy)
        repository.write(other, "class OtherTest\n")
        repository.write("notes.md", "x\n")
        repository.commit()
        val same = check()
        repository.write(sleepyTest, "class SleepyTest\n")
        repository.write(other, "class NextTest\n")
        repository.write("src/test/kotlin/EarlierTest.kt", "class LaterTest\n")
        repository.write("notes.md", "y\n")

        val changed = check()

        assertThat(OutputRows.kinds(same.notes.joinToString("\n"))).doesNotContain("different-working-tree")
        assertThat(changed.exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(OutputRows.placesAndKinds(changed.notes.joinToString("\n")))
            .containsExactly(null to "different-working-tree")
        assertThat(changed.notes.single()).contains(sleepyTest, other).doesNotContain("EarlierTest", "notes.md")
    }

    @Test
    fun `compares the tests and the baseline of a commit with its parent`() {
        val test = "src/test/kotlin/CartTest.kt"
        val checked =
            "import org.assertj.core.api.Assertions.assertThat\nimport org.junit.jupiter.api.Test\n\n" +
                "class CartTest {\n    @Test\n    fun total() {\n        assertThat(total()).isEqualTo(3)\n" +
                "        assertThat(count()).isEqualTo(1)\n    }\n}\n"
        repository.write(test, checked)
        repository.write("code-slop-baseline.csv", "rule,file,count\nfixed-wait,$test,1\n")
        repository.commit()
        repository.write(test, checked.replace("        assertThat(count()).isEqualTo(1)\n", ""))
        repository.write("code-slop-baseline.csv", "rule,file,count\nfixed-wait,$test,2\n")
        repository.commit()

        val found = check().issues.joinToString("\n")

        assertThat(found).contains("$test: [fewer-assertions]", "code-slop-baseline.csv: [raised-baseline-count]")
    }

    @Test
    fun `advises no suppression comment for a commit whose only finding comes from the comparison with its parent`() {
        val test = "src/test/kotlin/CartTest.kt"
        val checked =
            "import org.assertj.core.api.Assertions.assertThat\nimport org.junit.jupiter.api.Test\n\n" +
                "class CartTest {\n    @Test\n    fun total() {\n        assertThat(total()).isEqualTo(3)\n" +
                "        assertThat(count()).isEqualTo(1)\n    }\n}\n"
        repository.write(test, checked)
        repository.commit()
        repository.write(test, checked.replace("        assertThat(count()).isEqualTo(1)\n", ""))
        repository.commit()

        val result = check()

        assertThat(result.issues.map { it.path to it.kind }).containsExactly(test to "fewer-assertions")
        assertThat(OutputRows.kinds(result.notes.joinToString("\n"))).containsExactly("advice")
        assertThat(result.notes.joinToString()).doesNotContain(SuppressionExample(Config.EMPTY).directive())
    }

    @Test
    fun `does not take a test file that the commit changes and the working tree lacks for a deleted one`() {
        val test = "tests/order.bats"
        val checked = $$"@test \"x\" {\n    run true\n    [ \"$status\" -eq 0 ]\n}\n"
        repository.write(test, checked)
        repository.commit()
        repository.write(test, "$checked# checked\n")
        repository.commit()
        Files.delete(repository.root.resolve(test))

        assertThat(check().issues.map { it.path to it.kind }).containsExactly(test to "unreadable-test-file")
    }

    @Test
    fun `reads the configuration of the parent, so that a commit does not turn the scan off for itself`() {
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write(
            "code-slop.toml",
            "[tests]\nexclude = [{ path = \"src/**\", reason = \"the agent wrote it\" }]\n"
        )
        repository.write(sleepyTest, sleepy)
        repository.commit()

        assertThat(check().issues.joinToString()).contains("$sleepyTest:6: [fixed-wait]")
    }

    @Test
    fun `reads the configuration of a parent as it is, so that the upgrade commit names its old keys`() {
        val test = "test/orders.bats"
        val bats = $$"@test \"starts\" {\n    run start\n    [ \"$status\" -eq 0 ]\n}\n"
        val earlier = "[tests.searches]\ncalls = [\"verify_output\"]\nreason = \"verify_output asserts the output\"\n"
        repository.write("code-slop.toml", earlier)
        repository.write(test, bats)
        repository.commit()
        repository.write("code-slop.toml", earlier.replace("tests.searches", "tests.queries"))
        repository.write(test, $$"$$bats\n@test \"stops\" {\n    run stop\n    [ \"$status\" -eq 0 ]\n}\n")
        repository.commit()

        val result = check()

        assertThat(result.exitCode).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(result.issues).anySatisfy {
            assertThat(it.path).isEqualTo("code-slop.toml")
            assertThat(it.message).contains("[tests]", "searches")
        }
    }

    @Test
    fun `scans the test files of a merge that differ from its first parent`() {
        repository.write("README.md", "x\n")
        repository.commit()
        repository.git("checkout", "-q", "-b", "side")
        repository.write(sleepyTest, sleepy)
        repository.commit()
        repository.git("checkout", "-q", "main")
        repository.write("src/test/kotlin/OtherTest.kt", sleepy.replace("SleepyTest", "OtherTest"))
        repository.commit()
        repository.git("merge", "-q", "--no-ff", "--no-edit", "side")

        val issues = check().issues

        assertThat(issues.map { it.path to it.line }).containsExactly(sleepyTest to SLEEP_LINE)
    }

    @Test
    fun `scans a test file over two million bytes as any other`() {
        repository.write("README.md", "x\n")
        repository.commit()
        repository.write(sleepyTest, sleepy + "// ${"padding ".repeat(12)}\n".repeat(LARGE_LINES))
        repository.commit()

        assertThat(check().issues.map { it.path to it.line }).containsExactly(sleepyTest to SLEEP_LINE)
    }

    private companion object {
        const val SLEEP_LINE = 6
        const val LARGE_LINES = 20_202
    }
}
