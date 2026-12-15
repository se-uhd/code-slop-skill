package de.seuhd.codeslop.cli.mutation.shell

import de.seuhd.codeslop.cli.mutation.Mutant
import de.seuhd.codeslop.cli.mutation.MutantStatus
import de.seuhd.codeslop.cli.mutation.MutationAdapter
import de.seuhd.codeslop.cli.mutation.MutationReport
import java.nio.file.Files
import java.nio.file.Path

/**
 * Reads the report of the shell sampler in `mutation/shell-sampler/`, which [ShellSampler] runs. A line of
 * `results.tsv` holds the file, line, operator, status, mutated line, and the failing tests separated by `|`. A test is
 * `<file>: <name>` where the runner writes the file. The tests are the last field, even where a tab in the mutated line
 * added fields in an older run. `tests.tsv` lists the file and name of every test. Without it, or when several files
 * have a test with the name of a killing test, the report cannot show which tests do not kill a mutant.
 */
class ShellSamplerAdapter : MutationAdapter {
    override val tool = "shell-sampler"
    override val languages = SamplerOperators.languages
    override val modes = SamplerModes.modes

    override fun parse(report: Path): MutationReport {
        val mutants =
            Files
                .readAllLines(report)
                .filter { it.isNotBlank() }
                .map { it.split('\t') }
                .filter { it.size >= MIN_FIELDS }
                .map {
                    Mutant(
                        file = it[0],
                        line = it[1].toIntOrNull() ?: 0,
                        mutator = it[2],
                        status = status(it[STATUS]),
                        killingTests =
                            it
                                .takeIf { fields -> fields.size > TESTS }
                                ?.last()
                                ?.split('|')
                                ?.filter { test -> test.isNotBlank() }
                                .orEmpty()
                    )
                }
        val testList = report.resolveSibling("tests.tsv")
        if (!Files.isRegularFile(testList)) {
            return MutationReport(tool, mutants, mutants.flatMap { it.killingTests }.distinct(), NO_TEST_LIST)
        }
        val tests =
            Files.readAllLines(testList).filter { it.isNotBlank() }.map {
                it.substringBefore('\t') to it.substringAfter('\t')
            }
        val keys = tests.map { (file, name) -> "$file: $name" }
        val byName = tests.groupBy({ it.second }, { "${it.first}: ${it.second}" })
        val resolve = { test: String -> if (test in keys) test else byName[test]?.singleOrNull() ?: test }
        val resolved = mutants.map { it.copy(killingTests = it.killingTests.map(resolve)) }
        val ambiguous = resolved.flatMap { it.killingTests }.any { it !in keys && it in byName }
        return MutationReport(tool, resolved, keys, AMBIGUOUS.takeIf { ambiguous })
    }

    private fun status(value: String): MutantStatus = STATUSES[value] ?: MutantStatus.INVALID

    private companion object {
        private val STATUSES =
            mapOf(
                "killed" to MutantStatus.KILLED,
                "survived" to MutantStatus.SURVIVED,
                "timed-out" to MutantStatus.TIMED_OUT,
                "uncovered" to MutantStatus.NO_COVERAGE
            )
        const val NO_TEST_LIST = "tests.tsv is missing next to the results, so the report names only the killing tests"
        const val AMBIGUOUS = "a killing test has no file, and several files have a test with its name"
        const val MIN_FIELDS = 4
        const val STATUS = 3
        const val TESTS = 5
    }
}
