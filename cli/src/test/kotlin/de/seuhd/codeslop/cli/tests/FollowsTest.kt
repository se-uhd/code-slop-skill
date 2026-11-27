package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.Options
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

class FollowsTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work) }
    private val test = "src/port.test.ts"

    private fun rules() = Scanner(repository.root, Config.EMPTY).scan(listOf(test)).errors.map { it.rule }

    private fun updateFollows() {
        val quiet = PrintStream(ByteArrayOutputStream())
        ScanTestsCommand(repository.root, Config.EMPTY, quiet, quiet).run(Options.parse(listOf("--update-follows")))
    }

    @Test
    fun `asks for the hash, records it, and fails when the followed function changes`() {
        repository.write("Sources/main.swift", "func apply(_ update: Int) -> Int {\n    return update + 1\n}\n")
        repository.write(
            test,
            "// code-slop: follows Sources/main.swift#apply\nexport const apply = (u: number) => u + 1\n"
        )

        val missing = rules()
        updateFollows()
        val recorded = rules()
        repository.write("Sources/main.swift", "func apply(_ update: Int) -> Int {\n    return update + 2\n}\n")
        val changed = rules()

        assertThat(missing).containsExactly("T6c")
        assertThat(Files.readString(repository.root.resolve(test))).containsPattern("sha256:[0-9a-f]{12}")
        assertThat(recorded).isEmpty()
        assertThat(changed).containsExactly("T6c")
    }

    @Test
    fun `fails when the followed function does not exist`() {
        repository.write("Sources/main.swift", "func other() {\n}\n")
        repository.write(test, "// code-slop: follows Sources/main.swift#\"apply(_ update:\" sha256:000000000000\n")

        assertThat(rules()).containsExactly("T6c")
    }
}
