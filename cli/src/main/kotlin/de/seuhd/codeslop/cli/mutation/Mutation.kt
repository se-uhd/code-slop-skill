package de.seuhd.codeslop.cli.mutation

import java.nio.file.Path
import java.util.ServiceLoader

/** The outcome of one mutant, in the terms of every mutation testing tool. */
enum class MutantStatus {
    /** A test failed on the mutant. */
    KILLED,

    /** The tests that cover the mutant passed. */
    SURVIVED,

    /** No test runs the mutated code. */
    NO_COVERAGE,
    TIMED_OUT,

    /** The mutant does not compile or crashes the run, so the mutation score and the test strength leave it out. */
    INVALID
}

/**
 * A mutant of a production file, with the tests that killed it and the tests that ran it, where the report names them.
 * [unit] is the unit of code that the tool mutated where the report names one, such as a class of the JVM.
 */
data class Mutant(
    val file: String,
    val line: Int,
    val mutator: String,
    val status: MutantStatus,
    val killingTests: List<String> = emptyList(),
    val coveringTests: List<String> = emptyList(),
    val unit: String? = null
)

/**
 * The mutants of one run of a tool, and all tests of the run, also those that killed no mutant. A report that does not
 * name the killing tests of each killed mutant or does not list every test says why in [unknownKillingTests].
 */
data class MutationReport(
    val tool: String,
    val mutants: List<Mutant>,
    val tests: List<String>,
    val unknownKillingTests: String? = null
)

/**
 * Parses the report of one mutation testing tool into the common model. Each adapter is a service in
 * `META-INF/services`, and `plugins/code-slop/mutation/<tool>/README.md` tells how to run the tool.
 */
interface MutationAdapter {
    /** The name of the tool and of its directory under `mutation/`, such as `pit`. */
    val tool: String

    /** The IDs of the languages that the tool mutates, for which `vendor` copies its directory. */
    val languages: Set<String>

    /** The names of the tool, such as `PIT` and `pitest`, which no general rule may use. */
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
