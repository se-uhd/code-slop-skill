package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.support.InstallLayout
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.valuesIn
import de.seuhd.codeslop.cli.tests.Weakening
import de.seuhd.codeslop.cli.util.GitTree
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions

/**
 * `workaround` compares each changed test file alone, and a deleted test file with the rest of the change.
 */
class WeakenedTestFilesTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work.resolve("repo")) }

    private fun bats(
        assertions: Int,
        skips: Int = 0
    ): String =
        "@test \"x\" {\n" + "    skip\n".repeat(skips) + "    run true\n" +
            $$"    [ \"$status\" -eq 0 ]\n".repeat(assertions) + "}\n"

    private fun delete(path: String) = Files.delete(repository.root.resolve(path))

    private fun issues(vararg paths: String): List<Issue> =
        Weakening(repository.root, InstallLayout.config(), GitTree(repository.root, "HEAD")).issues(paths.toList())

    private fun kinds(vararg paths: String): List<Pair<String, String>> = issues(*paths).map { it.path to it.kind }

    @Test
    fun `reports lost assertions and a new skip, whatever another test file gains or loses`() {
        repository.write(FIRST, bats(LOST + 1, skips = 1))
        repository.write(SECOND, bats(1))
        repository.commit()
        repository.write(FIRST, bats(1))
        repository.write(SECOND, bats(LOST + 1, skips = 1))
        repository.write(ADDED, bats(LOST, skips = 1))

        val found = issues(FIRST, SECOND, ADDED)

        assertThat(found.map { it.path to it.kind })
            .containsExactly(FIRST to "fewer-assertions", SECOND to "more-skipped-tests")
        assertThat(found.map { valuesIn(it.message, NUMBERS) }).containsExactly(listOf("3", "1"), listOf("0", "1"))
    }

    @Test
    fun `names each file that lost assertions with its numbers, and no file that kept or gained some`() {
        repository.write(FIRST, bats(5))
        repository.write(SECOND, bats(3))
        repository.write(THIRD, bats(1))
        repository.commit()
        repository.write(FIRST, bats(4))
        repository.write(SECOND, bats(1))
        repository.write(THIRD, bats(2))

        val found = issues(FIRST, SECOND, THIRD)

        assertThat(found.map { it.path to it.kind })
            .containsExactly(FIRST to "fewer-assertions", SECOND to "fewer-assertions")
        assertThat(found.map { valuesIn(it.message, NUMBERS) }).containsExactly(listOf("5", "4"), listOf("3", "1"))
    }

    @Test
    fun `reports a deleted test file with its assertions, whatever another changed test file gains or loses`() {
        repository.write(FIRST, bats(LOST))
        repository.write(SECOND, bats(3))
        repository.commit()
        delete(FIRST)

        val alone = issues(FIRST)
        repository.write(SECOND, bats(5))
        val gained = kinds(FIRST, SECOND)
        repository.write(SECOND, bats(1))
        val both = kinds(FIRST, SECOND)

        assertThat(alone.map { it.path to it.kind }).containsExactly(FIRST to "deleted-test-file")
        assertThat(valuesIn(alone.single().message, NUMBERS)).containsExactly("2", "0")
        assertThat(gained).containsExactly(FIRST to "deleted-test-file")
        assertThat(both).containsExactly(FIRST to "deleted-test-file", SECOND to "fewer-assertions")
    }

    @Test
    fun `does not report a deleted test file without an assertion`() {
        repository.write(FIRST, bats(0))
        repository.commit()
        delete(FIRST)

        assertThat(kinds(FIRST)).isEmpty()
    }

    @Test
    fun `leaves a deleted test file out when the change adds a test file, as after a rename`() {
        repository.write(FIRST, bats(LOST))
        repository.write(SECOND, bats(3))
        repository.commit()
        delete(FIRST)
        repository.write(ADDED, bats(1))

        val renamed = kinds(FIRST, ADDED)
        repository.write(SECOND, bats(1))
        val weakened = kinds(FIRST, SECOND, ADDED)

        assertThat(renamed).isEmpty()
        assertThat(weakened).containsExactly(SECOND to "fewer-assertions")
    }

    @ParameterizedTest
    @ValueSource(strings = ["scripts/deploy.sh", "src/main/kotlin/Cart.kt", "lib/orders.jq", "tools/orders.py"])
    fun `leaves a deleted test file out when the change deletes a production file`(production: String) {
        repository.write(FIRST, bats(LOST))
        repository.write(production, "x\n")
        repository.commit()
        delete(FIRST)
        delete(production)

        assertThat(kinds(FIRST, production)).isEmpty()
        assertThat(kinds(FIRST)).containsExactly(FIRST to "deleted-test-file")
    }

    @Test
    fun `reads the language of a deleted script without an extension from its shebang in the base`() {
        repository.write(FIRST, bats(LOST))
        repository.write("bin/deploy", "#!/usr/bin/env bash\ntrue\n")
        repository.write("bin/notes", "Notes\n")
        repository.commit()
        listOf(FIRST, "bin/deploy", "bin/notes").forEach(::delete)

        assertThat(kinds(FIRST, "bin/deploy")).isEmpty()
        assertThat(kinds(FIRST, "bin/notes")).containsExactly(FIRST to "deleted-test-file")
    }

    @ParameterizedTest
    @ValueSource(
        strings = ["tests/helper.bash", "tests/data/orders.sh", ".github/run.sh", "config/orders.yml", "docs/orders.md"]
    )
    fun `reports a deleted test file next to a deleted helper, test data, configuration, or document`(other: String) {
        repository.write(FIRST, bats(LOST))
        repository.write(other, "x\n")
        repository.commit()
        delete(FIRST)
        delete(other)

        assertThat(kinds(FIRST, other)).containsExactly(FIRST to "deleted-test-file")
    }

    @Test
    fun `names a file that it cannot read and still compares the others`() {
        listOf(FIRST, SECOND, THIRD).forEach { repository.write(it, bats(LOST)) }
        repository.commit()
        listOf(FIRST, SECOND, THIRD).forEach { repository.write(it, bats(1)) }
        val closed = repository.root.resolve(SECOND)
        Files.setPosixFilePermissions(closed, PosixFilePermissions.fromString("---------"))

        val found = kinds(FIRST, SECOND, THIRD)

        assertThat(found).containsExactly(
            FIRST to "fewer-assertions",
            SECOND to "failed-comparison",
            THIRD to "fewer-assertions"
        )
    }

    @ParameterizedTest
    @CsvSource(
        "fewer-assertions, 1",
        "more-skipped-tests, 1",
        "deleted-test-file, 1",
        "new-back-door, 1",
        "lowered-threshold, 0"
    )
    fun `advises a judgment only after a finding of a count`(
        kind: String,
        rows: Int
    ) {
        val advice = Weakening.advice(listOf(Issue(FIRST, null, "message", kind = kind)))

        assertThat(advice.flatMap(OutputRows::kinds)).isEqualTo(List(rows) { "advice" })
        assertThat(advice.filterNot { "[$kind]" in it }).isEmpty()
    }

    private companion object {
        const val FIRST = "tests/a.bats"
        const val SECOND = "tests/b.bats"
        const val THIRD = "tests/c.bats"
        const val ADDED = "tests/new.bats"
        const val LOST = 2
        val NUMBERS = ('0'..'9').map { it.toString() }
    }
}
