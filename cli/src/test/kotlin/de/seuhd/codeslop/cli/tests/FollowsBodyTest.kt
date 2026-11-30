package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.Options
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Path

class FollowsBodyTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work) }
    private val test = "src/cart.test.ts"
    private val production = "src/main/kotlin/Cart.kt"

    private fun rules() = Scanner(repository.root, Config.EMPTY).scan(listOf(test)).errors.map { it.rule }

    private fun updateFollows() {
        val quiet = PrintStream(ByteArrayOutputStream())
        ScanTestsCommand(repository.root, Config.EMPTY, quiet, quiet).run(Options.parse(listOf("--update-follows")))
    }

    private fun total(result: String) =
        "fun total(items: List<Int>, rule: (Int) -> Int = { it }): Int {\n    return $result\n}\n"

    @Test
    fun `hashes the body of a function past a lambda in its parameters`() {
        repository.write(production, total("items.sumOf(rule)"))
        repository.write(test, "// code-slop: follows $production#total\nexport const total = (xs) => xs.length\n")
        updateFollows()

        val recorded = rules()
        repository.write(production, total("items.sumOf(rule) + 1"))
        val changed = rules()

        assertThat(recorded).isEmpty()
        assertThat(changed).containsExactly("tests-copied-production-function")
    }
}
