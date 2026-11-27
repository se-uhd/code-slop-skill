package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.Repository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isRegularFile
import kotlin.io.path.readLines
import kotlin.io.path.readText

/**
 * The syntactic variants of `src/test/resources/variants/`: each line with a comment `lab <ID> <rules>` gives an error
 * of each rule, `lab <ID> miss <rule>: <reason>` documents a variant that the scanner does not reach, and a fixture
 * gives no error without a comment.
 */
class VariantsTest {
    /** A comment of a fixture: the variant, the file and line, and the rules that the line gives. */
    data class Marker(
        val fixture: String,
        val path: String,
        val line: Int,
        val id: String,
        val rules: Set<String>,
        val miss: Boolean
    ) {
        override fun toString(): String =
            "$id ${if (miss) "misses" else "gives"} ${rules.joinToString()} in $path:$line"
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("markers")
    fun `the line of a variant gives the errors of its rules`(marker: Marker) {
        val errors = errors(marker.fixture).filter { it.path == marker.path && it.line == marker.line }.map { it.rule }

        if (marker.miss) {
            assertThat(
                errors
            ).describedAs("an error that the variant does not reach yet").doesNotContainAnyElementsOf(marker.rules)
        } else {
            assertThat(errors).containsAll(marker.rules)
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fixtures")
    fun `a fixture gives no error on a line without a comment`(fixture: String) {
        val expected =
            markers().filter { it.fixture == fixture && !it.miss }.flatMap { marker ->
                marker.rules.map { "${marker.path}:${marker.line} $it" }
            }

        assertThat(
            errors(fixture).map { "${it.path}:${it.line} ${it.rule}" }
        ).containsExactlyInAnyOrderElementsOf(expected)
    }

    companion object {
        @TempDir
        @JvmStatic
        lateinit var work: Path

        private val ROOT: Path = Path.of(System.getProperty("user.dir"), "src/test/resources/variants")
        private val MARKER = Regex("""lab (\S+) (miss )?([A-Za-z0-9]+(?:,[A-Za-z0-9]+)*)""")
        private val scans = mutableMapOf<String, List<Finding>>()

        @JvmStatic
        fun fixtures(): List<String> =
            Files.list(ROOT).use { dirs ->
                dirs.map { it.fileName.toString() }.sorted().toList()
            }

        @JvmStatic
        fun markers(): List<Marker> =
            fixtures().flatMap { fixture ->
                files(fixture).flatMap { (path, file) ->
                    file.readLines().withIndex().mapNotNull { (index, line) ->
                        MARKER.find(line)?.let {
                            Marker(
                                fixture,
                                path,
                                index + 1,
                                it.groupValues[1],
                                it.groupValues[3].split(',').toSet(),
                                it.groupValues[2].isNotEmpty()
                            )
                        }
                    }
                }
            }

        private fun files(fixture: String): List<Pair<String, Path>> {
            val dir = ROOT.resolve(fixture)
            return Files.walk(dir).use { paths ->
                paths
                    .filter { it.isRegularFile() }
                    .map {
                        dir.relativize(it).invariantSeparatorsPathString.removeSuffix(".txt") to
                            it
                    }.toList()
            }
        }

        private fun errors(fixture: String): List<Finding> =
            scans.getOrPut(fixture) {
                val repository = Repository(work.resolve(fixture))
                val files = files(fixture)
                files.forEach { (path, file) -> repository.write(path, file.readText()) }
                Scanner(repository.root, Config.EMPTY).scan(files.map { it.first }).let { it.errors + it.tolerated }
            }
    }
}
