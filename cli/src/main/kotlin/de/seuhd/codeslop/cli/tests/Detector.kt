package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.lang.Blocks
import de.seuhd.codeslop.cli.lang.SourceFile
import java.util.ServiceLoader

/**
 * How a finding of a detector counts. An error fails the scan unless an escape hatch or the baseline covers it. A
 * candidate needs judgment, so only the review skills read it.
 */
enum class Severity { ERROR, CANDIDATE }

/** A place in a test file where a rule applies, with the message for the agent. */
data class Hit(
    val line: Int,
    val message: String
)

/**
 * The implementation of one general rule for one profile, such as N1 for `kotlin/junit5`. Each detector is a service
 * in `META-INF/services`, so that a new detector changes no other code. The profile [ANY] applies to test files of
 * every language.
 */
interface Detector {
    val rule: String
    val profile: String
    val severity: Severity get() = Severity.ERROR

    fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Hit>

    companion object {
        const val ANY = "*"
    }
}

/**
 * A detector that reports each match of [pattern] in the code of a file, outside comments and string literals, and
 * outside import statements unless [inImports] is set, and outside loops that wait for a condition unless
 * [inPollingLoops] is set.
 */
abstract class PatternDetector(
    override val rule: String,
    override val profile: String,
    pattern: String,
    private val message: String,
    override val severity: Severity = Severity.ERROR,
    private val inImports: Boolean = false,
    private val inPollingLoops: Boolean = true
) : Detector {
    private val regex = Regex(pattern, RegexOption.MULTILINE)

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Hit> =
        regex
            .findAll(file.code)
            .filter { inImports || !file.codeLines[file.lineOf(it.range.first) - 1].trimStart().startsWith("import ") }
            .filter { inPollingLoops || !Blocks.inPollingLoop(file, it.range.first) }
            .filter { accept(file, it) }
            .map { Hit(file.lineOf(it.range.first), message) }
            .distinct()
            .toList()

    /** Whether a match is a hit. The default accepts every match. */
    protected open fun accept(
        file: SourceFile,
        match: MatchResult
    ): Boolean = true
}

/** The registry of the detectors. */
object Detectors {
    val all: List<Detector> by lazy {
        ServiceLoader.load(Detector::class.java, Detector::class.java.classLoader).toList()
    }
}
