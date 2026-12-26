package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.checks.CommentCheck
import de.seuhd.codeslop.cli.config.Config
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.SoftAssertions
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isRegularFile
import kotlin.io.path.readLines
import kotlin.io.path.readText
import kotlin.io.path.writeText

/**
 * The syntactic variants in `src/test/resources/variants/`. Each line with a comment `variant <ID> <rules>` gives an
 * error for each rule, and `variant <ID> miss <rule>: <reason>` documents a variant that `scan-tests` misses. A line of
 * a fixture without such a comment does not give an error. Each fixture is one scan and one run of `check-comments`
 * with the configuration of the fixture, and each variant is a separate assertion.
 */
class VariantsTest {
    @TempDir
    lateinit var work: Path

    /** An error of a fixture: the file and line, and the rule of `scan-tests` or of `check-comments`. */
    data class Error(
        val path: String,
        val line: Int,
        val rule: String
    )

    /** A comment of a fixture: the variant, the file and line, and the rules that the line gives. */
    data class Marker(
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
    @MethodSource("fixtures")
    fun `each variant gives the errors of its rules, and no other line gives one`(fixture: String) {
        val errors = errors(fixture)
        val markers = markers(fixture)
        val soft = SoftAssertions()

        for (marker in markers) {
            val rules = errors.filter { it.path == marker.path && it.line == marker.line }.map { it.rule }
            if (marker.miss) {
                soft.assertThat(rules).describedAs(marker.toString()).doesNotContainAnyElementsOf(marker.rules)
            } else {
                soft.assertThat(rules).describedAs(marker.toString()).containsAll(marker.rules)
            }
        }
        val expected =
            markers.filter { !it.miss }.flatMap { marker -> marker.rules.map { "${marker.path}:${marker.line} $it" } }

        soft.assertAll()
        assertThat(errors.map { "${it.path}:${it.line} ${it.rule}" }).containsExactlyInAnyOrderElementsOf(expected)
    }

    private fun errors(fixture: String): List<Error> {
        val root = work.resolve(fixture)
        val files = files(fixture)
        for ([path, file] in files) {
            root.resolve(path).also { it.parent.createDirectories() }.writeText(file.readText())
        }
        val paths = files.map { it.first }
        val config = Config.load(root)
        val scan = Scanner(root, config, files = paths).scan(paths).let { it.errors + it.tolerated }
        val comments = CommentCheck().check(CheckRequest(root, config, CheckTarget.Files(paths.map(Path::of))))
        return scan.map { Error(it.path, it.line, it.rule) } +
            comments.issues.map { Error(it.path, it.line ?: 0, CHECKS.getValue(it.kind)) }
    }

    private companion object {
        val ROOT: Path = Path.of(System.getProperty("user.dir"), "src/test/resources/variants")
        private const val KEY = """[a-z]+(?:-[a-z]+)+"""
        val MARKER = Regex("""variant (\S+) (miss )?($KEY(?:,$KEY)*)""")

        // ADR-018 the fixtures name a check of the comment convention by its name in [comments] rules
        private val CHECKS =
            mapOf(
                "comment-that-is-not-a-reference" to "comment-is-a-reference",
                "reference-to-missing-record" to "comment-is-a-reference",
                "reference-to-missing-document" to "comment-is-a-reference",
                "reference-to-missing-heading" to "comment-is-a-reference",
                "long-reference" to "short-reference",
                "long-doc-comment" to "short-doc-comment",
                "contract-without-doc-comment" to "contract-has-doc-comment",
                "long-comment-line" to "short-comment-lines"
            )

        @JvmStatic
        fun fixtures(): List<String> =
            Files.list(ROOT).use { dirs ->
                dirs.map { it.fileName.toString() }.sorted().toList()
            }

        fun markers(fixture: String): List<Marker> =
            files(fixture).flatMap { [path, file] ->
                file.readLines().withIndex().mapNotNull { [index, line] ->
                    MARKER.find(line)?.let {
                        val [id, miss, rules] = it.destructured
                        Marker(path, index + 1, id, rules.split(',').toSet(), miss.isNotEmpty())
                    }
                }
            }

        fun files(fixture: String): List<Pair<String, Path>> {
            val dir = ROOT.resolve(fixture)
            return Files.walk(dir).use { paths ->
                paths
                    .filter { it.isRegularFile() }
                    .map { dir.relativize(it).invariantSeparatorsPathString.removeSuffix(".txt") to it }
                    .toList()
            }
        }
    }
}
