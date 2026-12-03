package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.lang.Call
import de.seuhd.codeslop.cli.lang.SourceFile
import java.util.ServiceLoader

/**
 * How a finding of a detector counts. An error fails the scan unless an exemption or the baseline covers it. A
 * candidate needs judgment, so only the review skills read it.
 */
enum class Severity { ERROR, CANDIDATE }

/** A place in a test file where a rule applies, with the message for the agent. */
data class Finding(
    val line: Int,
    val message: String
)

/**
 * The implementation of one general rule for one profile, such as `runner-skips-test-form` for `kotlin/junit5`. Each
 * detector is a service in `META-INF/services`, so that a new detector changes no other code. The profile [ANY] applies
 * to test files of every language.
 */
@JvmDefaultWithoutCompatibility
interface Detector {
    val rule: String
    val profile: String
    val severity: Severity get() = Severity.ERROR

    /** Whether the detector also reads the helpers of the tests, the files that a test file imports, such as a fake. */
    val helpers: Boolean get() = false

    fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding>

    companion object {
        const val ANY = "*"
    }
}

/**
 * A detector that reports each match of [pattern] in the code of a file, outside comments and string literals and
 * outside the tokens of import statements unless [inImports] is set. Code after an import on the same line counts.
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
    ): List<Finding> =
        regex
            .findAll(file.code)
            .filter { inImports || file.tokens.indexAt(it.range.first) !in file.imports.statements }
            .filter { accept(file, it) }
            .map { Finding(file.lineOf(it.range.first), message) }
            .distinct()
            .toList()

    /** Whether a match is a finding. The default accepts every match. */
    protected open fun accept(
        file: SourceFile,
        match: MatchResult
    ): Boolean = true
}

/** A detector that reports each call of a file that [matches] accepts, at the line of the called name. */
abstract class CallDetector(
    override val rule: String,
    override val profile: String,
    private val message: String
) : Detector {
    override fun detect(
        file: SourceFile,
        context: ScanContext
    ): List<Finding> =
        file.calls
            .filter { matches(file, it) }
            .map { Finding(it.line, message) }
            .distinct()

    protected abstract fun matches(
        file: SourceFile,
        call: Call
    ): Boolean
}

/** The registry of the detectors. */
object Detectors {
    val all: List<Detector> by lazy {
        ServiceLoader.load(Detector::class.java, Detector::class.java.classLoader).toList()
    }
}
