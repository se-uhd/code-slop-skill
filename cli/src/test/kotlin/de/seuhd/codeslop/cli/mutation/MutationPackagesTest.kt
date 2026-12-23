package de.seuhd.codeslop.cli.mutation

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString

/** The command line runs the mutation adapters through their interface, and no adapter imports the command line. */
class MutationPackagesTest {
    private val sources =
        // code-slop: allow testing-implementation-details the layers of ADR 004 limit the imports between the command
        // line and the adapters
        Path.of(System.getProperty("user.dir"), "src/main/kotlin/de/seuhd/codeslop/cli")

    private fun imports(
        file: Path,
        pattern: Regex
    ): List<String> =
        Files.readAllLines(file).mapNotNull { pattern.find(it)?.value }.map {
            "${sources.relativize(file).invariantSeparatorsPathString}: $it"
        }

    @Test
    fun `the command line does not import a mutation adapter, and no mutation package imports the command line`() {
        val mutation =
            Files.walk(sources.resolve("mutation")).use { paths ->
                paths.filter { it.toString().endsWith(".kt") }.toList()
            }

        val adapters = imports(sources.resolve("Main.kt"), ADAPTER)
        val commandLine = mutation.flatMap { imports(it, COMMAND_LINE) }

        assertThat(mutation).isNotEmpty()
        assertThat(adapters + commandLine).isEmpty()
    }

    private companion object {
        val ADAPTER = Regex("""^import de\.seuhd\.codeslop\.cli\.mutation\.[a-z]\w*\.\S+""")
        val COMMAND_LINE = Regex("""^import de\.seuhd\.codeslop\.cli\.[A-Z]\w*""")
    }
}
