package de.seuhd.codeslop.cli.mutation

import de.seuhd.codeslop.cli.util.Git
import java.io.PrintStream
import java.nio.file.Path
import java.util.ServiceLoader

/** The outcome of a mutant, in terms common to all mutation testing tools. */
enum class MutantStatus {
    /** A test failed on the mutant. */
    KILLED,

    /** The tests that cover the mutant passed. */
    SURVIVED,

    /** No test runs the mutated code. */
    NO_COVERAGE,
    TIMED_OUT,

    /** The mutant does not compile or crashes the run, so the mutation score and the test strength do not count it. */
    INVALID
}

/**
 * A mutant in a production file, with the tests that killed it and the tests that ran it if the report lists them.
 * [unit] is the unit of code that the tool mutated, such as a JVM class, if the report holds one.
 * [testsRun] is the number of tests that ran on the mutant if the report counts them.
 */
data class Mutant(
    val file: String,
    val line: Int,
    val mutator: String,
    val status: MutantStatus,
    val killingTests: List<String> = emptyList(),
    val coveringTests: List<String> = emptyList(),
    val unit: String? = null,
    val testsRun: Int = 0
)

/**
 * The mutants and the tests of one tool run, including the tests that did not kill a mutant. If the report does not
 * list the killing tests of each killed mutant or every test, [unknownKillingTests] gives the reason.
 */
data class MutationReport(
    val tool: String,
    val mutants: List<Mutant>,
    val tests: List<String>,
    val unknownKillingTests: String? = null
)

/**
 * Parses a report of one mutation testing tool into the common model. Each adapter is registered as a service in
 * `META-INF/services`, and `plugins/code-slop/mutation/<tool>/README.md` has the steps to run the tool.
 */
interface MutationAdapter {
    /** The name of the tool and its directory under `mutation/`, such as `pit`. */
    val tool: String

    /** The IDs of the languages that the tool mutates. `vendor` copies the tool directory for these languages. */
    val languages: Set<String>

    /** The names of the tool, such as `PIT` and `pitest`. A general rule must not use them. */
    val names: List<String> get() = listOf(tool)

    fun parse(report: Path): MutationReport

    /** The modes that the tool adds to `code-slop mutation` besides the summary, such as `--targets` for PIT. */
    val modes: List<MutationMode> get() = emptyList()
}

/**
 * A mode of `code-slop mutation --tool <tool>` that an adapter adds besides the summary, such as selecting the classes
 * that a change affects. The command line runs a mode through this interface, so it does not import any adapter.
 */
interface MutationMode {
    /** The flag that selects the mode, such as `--targets`. */
    val flag: String

    /** The options of the mode that take a value, such as `--since`. */
    val options: Set<String>

    /** Runs the mode for [request], and then the command exits with 0. Invalid input throws [MutationModeException]. */
    fun run(request: Request)

    /** The [report] of a run, the [values] given for the [options], and the working directory and output streams. */
    data class Request(
        val report: Path,
        val values: Map<String, String>,
        val workingDir: Path,
        val out: PrintStream,
        val err: PrintStream
    ) {
        /** The repository: `--root` relative to the working directory, or the worktree of the working directory. */
        fun root(outside: String): Path =
            values["--root"]?.let { workingDir.resolve(it) } ?: Git.toplevel(workingDir)
                ?: throw MutationModeException(outside)
    }
}

/** An invalid use of a [MutationMode], which the command line reports as a usage error. */
class MutationModeException(
    message: String,
    cause: Throwable? = null
) : IllegalArgumentException(message, cause)

/** The registry of the mutation adapters. */
object MutationAdapters {
    val all: List<MutationAdapter> by lazy {
        ServiceLoader.load(MutationAdapter::class.java, MutationAdapter::class.java.classLoader).toList()
    }

    fun byTool(tool: String): MutationAdapter? = all.firstOrNull { it.tool == tool }
}
