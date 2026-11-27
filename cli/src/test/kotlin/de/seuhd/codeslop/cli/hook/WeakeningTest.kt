package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.tests.Weakening
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** A2 in diff mode: a change that removes assertions, adds a skip, lowers a threshold, or raises the baseline. */
class WeakeningTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work.resolve("repo")) }
    private val test = "src/test/kotlin/CartTest.kt"
    private val checked =
        "class CartTest {\n    @Test\n    fun total() {\n        assertThat(total()).isEqualTo(3)\n" +
            "        assertThat(count()).isEqualTo(1)\n    }\n}\n"

    private fun weakened(vararg paths: String) =
        Weakening(repository.root, Config.EMPTY, "HEAD").violations(paths.toList()).map { it.path }

    @Test
    fun `a removed assertion and a new skip of a test fail, and an unchanged test passes`() {
        repository.write(test, checked)
        repository.commit()

        val unchanged = weakened(test)
        repository.write(test, checked.replace("        assertThat(count()).isEqualTo(1)\n", ""))
        val removed = weakened(test)
        repository.write(test, checked.replace("    @Test\n", "    @Disabled(\"slow on CI\")\n    @Test\n"))
        val skipped = weakened(test)

        assertThat(unchanged).isEmpty()
        assertThat(removed).containsExactly(test)
        assertThat(skipped).containsExactly(test)
    }

    @Test
    fun `a lower threshold of a build file fails, and a higher one passes`() {
        repository.write("gradle.properties", "coverageLines=0.90\nmutationThreshold=90\n")
        repository.commit()

        repository.write("gradle.properties", "coverageLines=0.95\nmutationThreshold=85\n")

        assertThat(Weakening(repository.root, Config.EMPTY, "HEAD").violations(listOf("gradle.properties")))
            .singleElement()
            .satisfies({ assertThat(it.message).contains("mutationThreshold").contains("85") })
    }

    @Test
    fun `the Stop hook blocks a raised baseline, also when the shell edited it`() {
        repository.write(test, checked)
        repository.write("code-slop-baseline.tsv", "# baseline\nI5\t$test\t1\n")
        repository.commit()
        repository.write("code-slop-baseline.tsv", "# baseline\nI5\t$test\t2\nT3\t$test\t1\n")

        val output = Dispatcher(repository.root).handle(Events.parse("claude", "stop", repository.root))

        assertThat(output.exitCode).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(output.stdout)
            .contains("\"block\"")
            .contains("[A2]")
            .contains("I5")
            .contains("T3")
    }

    @Test
    fun `an edit of the baseline that raises a count fails right away`() {
        repository.write("code-slop-baseline.tsv", "# baseline\nI5\t$test\t1\n")
        repository.commit()
        repository.write("code-slop-baseline.tsv", "# baseline\nI5\t$test\t3\n")

        val output =
            Dispatcher(
                repository.root
            ).handle(Events.edit("claude", repository.root, "code-slop-baseline.tsv"))

        assertThat(output.exitCode).isEqualTo(CheckResult.EXIT_VIOLATIONS)
        assertThat(output.stderr).contains("[A2]")
    }
}
