package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.valuesIn
import de.seuhd.codeslop.cli.tests.Weakening
import de.seuhd.codeslop.cli.util.GitTree
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.nio.file.Files
import java.nio.file.Path

/**
 * `workaround` reports a threshold that a build file no longer holds as a lowered one, unless another build file of
 * the change takes the setting over or the change deletes production code together with the build file.
 */
class RemovedThresholdsTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work.resolve("repo")) }

    private fun rules(vararg minimums: String): String =
        minimums.joinToString("", "violationRules {\n", "}\n") { "    rule { minimum = \"$it\".toBigDecimal() }\n" }

    private fun delete(path: String) = Files.delete(repository.root.resolve(path))

    private fun issues(vararg paths: String): List<Issue> =
        Weakening(repository.root, Config.EMPTY, GitTree(repository.root, "HEAD")).issues(paths.toList())

    private fun kinds(vararg paths: String): List<Pair<String, String>> = issues(*paths).map { it.path to it.kind }

    @Test
    fun `reports a threshold that the build file no longer holds, with its last value`() {
        repository.write(PROPERTIES, "version=1\nmutationThreshold=90\ncoverageLines=0.80\n")
        repository.commit()
        repository.write(PROPERTIES, "coverageLines=0.80\n")

        val found = issues(PROPERTIES)

        assertThat(found.map { it.path to it.kind }).containsExactly(PROPERTIES to "lowered-threshold")
        assertThat(valuesIn(found.single().message, "version", "mutationThreshold", "coverageLines", "90.0"))
            .containsExactly("mutationThreshold", "90.0")
    }

    @ParameterizedTest
    @CsvSource("0.80, true", "0.85, true", "0.75, false")
    fun `passes a threshold that moves to another build file with at least its value`(
        value: String,
        passes: Boolean
    ) {
        repository.write(BUILD, rules("0.80"))
        repository.write(MODULE, "version = 1\n")
        repository.commit()
        repository.write(BUILD, "version = 1\n")
        repository.write(MODULE, rules(value))
        repository.write(ADDED, rules(value))
        val expected = if (passes) emptyList() else listOf(BUILD to "lowered-threshold")

        assertThat(kinds(BUILD, MODULE)).isEqualTo(expected)
        assertThat(kinds(BUILD, ADDED)).isEqualTo(expected)
        assertThat(kinds(BUILD)).containsExactly(BUILD to "lowered-threshold")
    }

    @Test
    fun `reports a removed threshold although another changed build file held the same one before`() {
        repository.write(BUILD, rules("0.80"))
        repository.write(MODULE, rules("0.80"))
        repository.commit()
        repository.write(BUILD, "version = 1\n")
        repository.write(MODULE, "version = 2\n" + rules("0.80"))

        assertThat(kinds(BUILD, MODULE)).containsExactly(BUILD to "lowered-threshold")
    }

    @Test
    fun `reports a lower threshold although another changed build file gains the old value`() {
        repository.write(BUILD, rules("0.80"))
        repository.commit()
        repository.write(BUILD, rules("0.50"))
        repository.write(ADDED, rules("0.80"))

        assertThat(kinds(BUILD, ADDED)).containsExactly(BUILD to "lowered-threshold")
    }

    @ParameterizedTest
    @CsvSource(
        "0.80 0.70, 0.70, 1 0.8",
        "0.80 0.70, 0.80, 2 0.7",
        "0.80, 0.50 0.80, ''",
        "0.80 0.70, 0.60 0.80 0.70, ''",
        "0.80, 0.50 0.60, 0.8 0.6",
        "0.80 0.70, 0.75, 1 0.8",
        "0.90 0.80 0.70, 0.60, 1 0.9 0.6 2 0.8 3 0.7",
        "0.80 0.70, 0.70 0.80, 1 0.8 0.7"
    )
    fun `compares the values of a key that a build file sets several times`(
        before: String,
        after: String,
        reported: String
    ) {
        repository.write(BUILD, rules(*before.split(' ').toTypedArray()))
        repository.commit()
        repository.write(BUILD, rules(*after.split(' ').toTypedArray()))

        val found = issues(BUILD)
        val values = found.flatMap { issue -> valuesIn(issue.message.replace(Regex("[()]"), " "), VALUES) }

        assertThat(found.map { it.path to it.kind }).allMatch { it == BUILD to "lowered-threshold" }
        assertThat(values.joinToString(" ")).isEqualTo(reported)
    }

    @Test
    fun `reports the thresholds of a deleted build file, and none when the change deletes production code`() {
        val production = "src/main/kotlin/Cart.kt"
        repository.write(CODECOV, "coverage:\n  status:\n    project:\n      default:\n        target: 80%\n")
        repository.write(production, "class Cart\n")
        repository.commit()
        delete(CODECOV)

        val alone = kinds(CODECOV)
        delete(production)

        assertThat(alone).containsExactly(CODECOV to "lowered-threshold")
        assertThat(kinds(CODECOV, production)).isEmpty()
    }

    @Test
    fun `reports a threshold that a remaining build file loses although the change deletes production code`() {
        val production = "src/main/kotlin/Cart.kt"
        repository.write(BUILD, rules("0.80"))
        repository.write(production, "class Cart\n")
        repository.commit()
        repository.write(BUILD, "version = 1\n")
        delete(production)

        assertThat(kinds(BUILD, production)).containsExactly(BUILD to "lowered-threshold")
    }

    @Test
    fun `passes a renamed build file that keeps its thresholds, and reports one that lowers them`() {
        repository.write(CODECOV, "coverage:\n  target: 80%\n")
        repository.commit()
        delete(CODECOV)
        repository.write("codecov.yaml", "coverage:\n  target: 80%\n")

        val kept = kinds(CODECOV, "codecov.yaml")
        repository.write("codecov.yaml", "coverage:\n  target: 70%\n")

        assertThat(kept).isEmpty()
        assertThat(kinds(CODECOV, "codecov.yaml")).containsExactly(CODECOV to "lowered-threshold")
    }

    @Test
    fun `does not read a build file that a symbolic link replaces or that replaces one`() {
        repository.write(BUILD, rules("0.80"))
        repository.write(OTHER, rules("0.80"))
        repository.write("shared/base.gradle.kts", rules("0.80"))
        Files.createDirectories(repository.root.resolve(MODULE).parent)
        Files.createSymbolicLink(repository.root.resolve(MODULE), Path.of("../shared/base.gradle.kts"))
        repository.commit()
        delete(BUILD)
        delete(MODULE)
        Files.createSymbolicLink(repository.root.resolve(BUILD), Path.of("shared/base.gradle.kts"))
        repository.write(MODULE, rules("0.80"))
        val linked = kinds(BUILD, MODULE)
        delete(OTHER)

        assertThat(linked).isEmpty()
        assertThat(kinds(BUILD, MODULE, OTHER)).containsExactly(OTHER to "lowered-threshold")
    }

    private companion object {
        const val PROPERTIES = "gradle.properties"
        const val BUILD = "build.gradle.kts"
        const val MODULE = "module/build.gradle.kts"
        const val ADDED = "convention/build.gradle.kts"
        const val OTHER = "other/build.gradle.kts"
        const val CODECOV = "codecov.yml"
        val VALUES = listOf("1", "2", "3", "0.5", "0.6", "0.7", "0.75", "0.8", "0.9")
    }
}
