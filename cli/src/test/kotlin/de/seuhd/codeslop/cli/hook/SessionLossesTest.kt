package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.RecordedSession
import de.seuhd.codeslop.cli.support.words
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

/**
 * The comparison of `check-changed-files` with the start of a session that `record-changed-files` recorded (ADR 034):
 * the assertions and thresholds that the session removes, and those that were lost before it.
 */
class SessionLossesTest : RecordedSession() {
    @Test
    fun `only shows a lower threshold of a build file that changed before the start, and blocks on a later change`() {
        val build = "gradle.properties"
        repository.write(build, "coverageMinimum=0.9\n")
        repository.commit()
        repository.write(build, "coverageMinimum=0.8\n")
        start()

        val before = endTurn()
        repository.write(build, "coverageMinimum=0.7\n")
        val after = endTurn()

        assertThat(before.code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(before.rows).containsExactly(otherHeading, build to "lowered-threshold")
        assertThat(after.code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(after.rows).containsExactly(blockHeading, build to "lowered-threshold")
    }

    @Test
    fun `only shows a test file that was deleted before the start, and blocks on one that the session deletes`() {
        val test = "import org.junit.jupiter.api.Test\n\nclass T {\n    @Test\n    fun t() = assertEquals(1, f())\n}\n"
        for (path in listOf(own, other)) repository.write(path, test)
        repository.commit()
        Files.delete(repository.root.resolve(other))
        start()

        val before = endTurn()
        Files.delete(repository.root.resolve(own))
        val after = endTurn()

        assertThat(before).isEqualTo(Run(CheckResult.EXIT_CLEAN, "", listOf(otherHeading, other to deleted)))
        assertThat(after.code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(after.rows)
            .containsExactly(blockHeading, own to deleted, null to "advice", otherHeading, other to deleted)
    }

    private fun checks(vararg names: String): String =
        names.joinToString("", "import org.junit.jupiter.api.Test\n\nclass T {\n", "}\n") {
            "    @Test\n    fun $it() = assertEquals(1, f())\n"
        }

    @Test
    fun `only shows a loss from before the session, and blocks on one of the session beside a gain of another test`() {
        val third = "src/test/kotlin/ThirdTest.kt"
        for (path in listOf(own, other, third)) repository.write(path, checks("a", "b", "c"))
        repository.commit()
        repository.write(other, checks("a", "b"))
        start()

        repository.write(third, checks("a", "b", "c", "d"))
        val gained = endTurn()
        repository.write(own, checks("a", "b"))
        val lost = endTurn()

        assertThat(gained)
            .isEqualTo(Run(CheckResult.EXIT_CLEAN, "", listOf(otherHeading, other to "fewer-assertions")))
        assertThat(lost.code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(lost.rows).containsExactly(
            blockHeading,
            own to "fewer-assertions",
            null to "advice",
            otherHeading,
            other to "fewer-assertions"
        )
    }

    @Test
    fun `compares with the start of the session also after a soft reset of an earlier commit`() {
        repository.write(other, checks("a"))
        repository.commit()
        repository.write(own, checks("a"))
        repository.commit()
        repository.write(own, checks("a") + "\n")
        start()

        repository.git("reset", "-q", "--soft", "HEAD~1")
        Files.delete(repository.root.resolve(other))
        val result = endTurn()

        assertThat(result.code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(result.rows).containsExactly(blockHeading, other to deleted, null to "advice")
    }

    @Test
    fun `does not list a loss from before the session once the session changes the file without a loss`() {
        repository.write(other, checks("a", "b", "c"))
        repository.commit()
        repository.write(other, checks("a", "b"))
        start()

        repository.write(other, checks("a", "b") + "\n")

        assertThat(endTurn()).isEqualTo(Run(CheckResult.EXIT_CLEAN, "", emptyList()))
    }

    @Test
    fun `blocks on a loss in a test file or a build file that got its checks before the start`() {
        repository.write(other, checks("a", "b", "c"))
        repository.write("gradle.properties", "mutationThreshold=90\n")
        repository.commit()
        repository.write(other, checks())
        repository.write(own, checks("a", "b", "c"))
        repository.write("gradle.properties", "x=1\n")
        repository.write("cli/gradle.properties", "mutationThreshold=90\n")
        start()
        start("s-2")

        val before = endTurn()
        repository.write(own, checks("a"))
        val tests = endTurn()
        repository.write(own, checks("a", "b", "c"))
        repository.write("cli/gradle.properties", "mutationThreshold=10\n")
        val thresholds = endTurn("s-2")

        assertThat(before.code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(tests.code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(tests.rows).startsWith(blockHeading, own to "fewer-assertions")
        assertThat(thresholds.rows).startsWith(blockHeading, "cli/gradle.properties" to "lowered-threshold")
    }

    @ParameterizedTest
    @ValueSource(booleans = [true, false])
    fun `counts the assertions of a helper that changed before the start as it was then`(committed: Boolean) {
        val test = "tests/a.bats"
        val calls = "load helper\n@test \"a\" {\n  check_ok\n  check_ok\n}\n"
        if (!committed) repository.write(test, calls)
        repository.write("tests/helper.bash", "check_ok() {\n  [ 1 -eq 1 ]\n  [ 2 -eq 2 ]\n}\n")
        repository.write(test, calls)
        if (committed) repository.commit()
        repository.write("tests/helper.bash", "# A comment\ncheck_ok() {\n  [ 1 -eq 1 ]\n  [ 2 -eq 2 ]\n}\n")
        start()

        val before = endTurn()
        repository.write(test, "load helper\n@test \"a\" {\n  true\n}\n")
        val after = endTurn()

        assertThat(before.rows.filter { it.second == "fewer-assertions" }).isEmpty()
        assertThat(after.code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(after.rows).contains(test to "fewer-assertions")
    }

    @Test
    fun `passes a test file deleted with a script without an extension that changed before the start`() {
        repository.write("bin/tool", "#!/usr/bin/env bash\ntrue\n")
        repository.write(own, checks("a"))
        repository.commit()
        repository.write("bin/tool", "#!/usr/bin/env bash\ntrue\ntrue\n")
        start()

        for (path in listOf("bin/tool", own)) Files.delete(repository.root.resolve(path))

        assertThat(endTurn()).isEqualTo(Run(CheckResult.EXIT_CLEAN, "", emptyList()))
    }

    @Test
    fun `compares no test and no threshold with tests = false of the configuration of HEAD`() {
        repository.write("code-slop.toml", "[hook]\ntests = false\n")
        for (path in listOf(own, other)) repository.write(path, checks("a", "b"))
        repository.commit()
        repository.write(other, checks("a"))
        start()
        repository.write(own, checks("a"))

        assertThat(endTurn()).isEqualTo(Run(CheckResult.EXIT_CLEAN, "", emptyList()))
    }

    @ParameterizedTest
    @CsvSource("rwx------, 0", "r-x------, 2")
    fun `only shows a failed comparison of a file that did not change, after Git deleted or refused its content`(
        permissions: String,
        code: Int
    ) {
        repository.write(own, checks("a"))
        val folder = repository.git("hash-object", own).take(2)
        val objects = Files.createDirectories(repository.root.resolve(".git/objects/$folder"))
        Files.setPosixFilePermissions(objects, PosixFilePermissions.fromString(permissions))
        val started = start()
        Files.setPosixFilePermissions(objects, PosixFilePermissions.fromString("rwx------"))
        repository.git("prune", "--expire=now")

        val untouched = endTurn()
        repository.write(own, checks("b"))
        val touched = endTurn()

        assertThat(started.code).isEqualTo(code)
        assertThat(untouched)
            .isEqualTo(Run(CheckResult.EXIT_CLEAN, "", listOf(otherHeading, own to "failed-comparison")))
        assertThat(touched.code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(touched.rows).startsWith(blockHeading, own to "failed-comparison")
    }

    @Test
    fun `blocks on a deleted test file beside a new one from before the start, and on a lost uncommitted test file`() {
        repository.write(other, checks("a"))
        repository.commit()
        repository.write(own, checks("a", "b"))
        start()
        start("s-2")

        Files.delete(repository.root.resolve(other))
        val committed = endTurn()
        repository.write(other, checks("a"))
        Files.delete(repository.root.resolve(own))
        val untracked = endTurn("s-2")

        assertThat(committed.code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(committed.rows).containsExactly(blockHeading, other to deleted, null to "advice")
        assertThat(untracked.rows).startsWith(blockHeading, own to deleted)
    }

    @Test
    fun `compares a file that a commit of the session changed with that commit`() {
        repository.write(own, checks("a"))
        repository.commit()
        repository.write(own, checks("a", "b", "c"))
        start()
        repository.write(own, checks("a", "b"))
        repository.commit()

        val committed = endTurn()
        repository.write(own, checks("a", "b") + "\n")
        val edited = endTurn()

        assertThat(listOf(committed, edited)).containsOnly(Run(CheckResult.EXIT_CLEAN, "", emptyList()))
    }

    @Test
    fun `blocks when Git deleted the stored content of a helper that a changed test called`() {
        repository.write("tests/helper.bash", "check_ok() {\n  [ 1 -eq 1 ]\n}\n")
        repository.write("tests/a.bats", "load helper\n@test \"a\" {\n  check_ok\n}\n")
        repository.commit()
        repository.write("tests/helper.bash", "check_ok() {\n  [ 2 -eq 2 ]\n}\n")
        start()
        repository.git("prune", "--expire=now")
        repository.write("tests/a.bats", "load helper\n@test \"a\" {\n  true\n}\n")

        val result = endTurn()

        assertThat(result.code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(result.rows).startsWith(blockHeading).contains("tests/a.bats" to "failed-comparison")
    }

    @Test
    fun `lists a test from before the start once when the session takes the assertions out of its helper`() {
        val test = "tests/a.bats"
        val calls = "load helper\n@test \"a\" {\n  check_ok\n}\n"
        repository.write("tests/helper.bash", "check_ok() {\n  [ 1 -eq 1 ]\n  [ 2 -eq 2 ]\n}\n")
        repository.write(test, "$calls@test \"b\" {\n  [ 3 -eq 3 ]\n}\n")
        repository.commit()
        repository.write(test, "$calls@test \"b\" {\n  skip\n}\n")
        start()
        repository.write("tests/helper.bash", "check_ok() {\n  true\n}\n")

        val [code, _, err] = printed(listOf("check-changed-files", "--session", "s-1"))

        assertThat(code).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(OutputRows.placesAndKinds(err)).containsExactly(
            otherHeading,
            "$test:6" to "neverfail-test",
            test to "fewer-assertions",
            test to "more-skipped-tests"
        )
        assertThat(err.lines().single { "[fewer-assertions]" in it }.words()).containsSubsequence("2", "0")
    }

    @Test
    fun `stores the content only of the test files and the build files among the changed files`() {
        fun objects() = repository.git("cat-file", "--batch-all-objects", "--batch-check=%(objectname)").lines()
        val compared =
            listOf(
                own to sleepy(10),
                "gradle.properties" to "minimumCoverage=80\n",
                "\"a.test.ts" to "c()\n",
                "build/a.test.ts" to "e()\n"
            )
        val others =
            listOf(
                "data.csv" to "a,b\n",
                "src/a.ts" to "a()\n",
                "node_modules/x/a.test.ts" to "b()\n",
                "tests/fixtures/a.yaml" to "a: 1\n",
                "b\nc.test.ts" to "d()\n",
                "server" to "a build output\n"
            )
        (compared + others).forEach { [path, text] -> repository.write(path, text) }
        val before = objects()

        val started = start()

        assertThat(started).isEqualTo(Run(CheckResult.EXIT_CLEAN, "", emptyList()))
        val stored = compared.map { [path, _] -> repository.git("hash-object", path) }
        assertThat(objects() - before.toSet()).containsExactlyInAnyOrderElementsOf(stored)
    }
}
