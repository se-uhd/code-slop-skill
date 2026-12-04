package de.seuhd.codeslop.cli.mutation.shell

import de.seuhd.codeslop.cli.mutation.Mutant
import de.seuhd.codeslop.cli.mutation.MutantStatus
import de.seuhd.codeslop.cli.mutation.MutationAdapter
import de.seuhd.codeslop.cli.mutation.MutationReport
import java.nio.file.Files
import java.nio.file.Path

/**
 * The shell sampler of `mutation/shell-sampler/`, whose runner is [ShellSampler]. Its `results.tsv` holds the file, the
 * line, the operator, the status, the mutated line, and the failing tests separated by `|`, each as `<file>: <name>`
 * where the runner names the file. The tests are the last field, also where a tab of the mutated line in an older run
 * added fields. `tests.tsv` holds the file and the name of every test. Without it, or with a killing test whose name
 * several files use, the report cannot tell which tests kill no mutant.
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
        const val AMBIGUOUS = "a killing test has no file, and several files have a test of its name"
        const val MIN_FIELDS = 4
        const val STATUS = 3
        const val TESTS = 5
    }
}
