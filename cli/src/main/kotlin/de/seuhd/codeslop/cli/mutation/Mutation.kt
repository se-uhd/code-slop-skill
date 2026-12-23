package de.seuhd.codeslop.cli.mutation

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

/** A mutant in a production file, with the tests that killed it and the tests that ran it if the report lists them. */
data class Mutant(
    val file: String,
    val line: Int,
    val mutator: String,
    val status: MutantStatus,
    val killingTests: List<String> = emptyList(),
    val coveringTests: List<String> = emptyList()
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
    /** The name of the tool and its directory under `mutation/`, such as `pitest`. */
    val tool: String

    /** The names of the tool, such as `PIT` and `pitest`. A rule must not use them. */
    val names: List<String> get() = listOf(tool)

    fun parse(report: Path): MutationReport
}

/** The registry of the mutation adapters. */
object MutationAdapters {
    val all: List<MutationAdapter> by lazy {
        ServiceLoader.load(MutationAdapter::class.java, MutationAdapter::class.java.classLoader).toList()
    }

    fun byTool(tool: String): MutationAdapter? = all.firstOrNull { it.tool == tool }
}
