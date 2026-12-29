package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.SourceFile
import java.util.ServiceLoader

/**
 * How a finding of a detector counts. An error fails the scan unless a suppression comment or the baseline covers
 * it. A warning needs judgment, so only the review skills read it.
 */
enum class Severity { ERROR, WARNING }

/** A place in a test file where a rule applies, with the message for the agent. */
data class DetectorIssue(
    val line: Int,
    val message: String
)

/**
 * The implementation of one rule for one profile, such as `neverfail-test` for `kotlin/junit5`. Each
 * detector is a service in `META-INF/services`, so adding a detector does not change other code. The profile [ANY]
 * applies to test files in every language.
 */
interface Detector {
    val rule: String
    val profile: String
    val severity: Severity get() = Severity.ERROR

    /**
     * Whether a stand-in, such as a fake that sleeps or reads the clock for a slow command or a service, shows the
     * finding on purpose, so that the scan skips the detector in the files that a test loads.
     */
    val standIn: Boolean get() = false

    fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue>

    /** The notes of a scan of the whole repository on [files], the scanned test files in which the rule is on. */
    fun notes(
        files: Sequence<SourceFile>,
        context: ScanContext
    ): List<String> = emptyList()

    companion object {
        const val ANY = "*"
    }
}

/**
 * A detector that reports each match of [pattern] in the code of a file, outside comments and string literals, and
 * outside import statements unless [inImports] is set. Code after an import on the same line still counts.
 */
abstract class PatternDetector(
    override val rule: String,
    override val profile: String,
    pattern: String,
    private val message: String,
    override val severity: Severity = Severity.ERROR,
    private val inImports: Boolean = false
) : Detector {
    private val regex = Regex(pattern, RegexOption.MULTILINE)

    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> =
        regex
            .findAll(file.code)
            .filter { inImports || file.tokens.indexAt(it.range.first) !in file.imports.statements }
            .filter { accept(file, it) }
            .map { DetectorIssue(file.lineOf(it.range.first), message) }
            .distinct()
            .toList()

    /** Whether a match is a finding. The default accepts every match. */
    protected open fun accept(
        file: SourceFile,
        match: MatchResult
    ): Boolean = true
}

/** A detector that reports each call in a file that [matches] accepts, at the line of the called name. */
abstract class CallDetector(
    override val rule: String,
    override val profile: String,
    private val message: String
) : Detector {
    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<DetectorIssue> =
        file.calls
            .filter { matches(file, it) }
            .map { DetectorIssue(it.line, message) }
            .distinct()

    protected abstract fun matches(
        file: SourceFile,
        call: Call
    ): Boolean
}

/** The detectors that the files in `META-INF/services` list. */
object Detectors {
    val all: List<Detector> by lazy {
        ServiceLoader.load(Detector::class.java, Detector::class.java.classLoader).toList()
    }
}
