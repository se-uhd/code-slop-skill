package de.seuhd.codeslop.cli.mutation.shell

import de.seuhd.codeslop.cli.mutation.Mutant
import de.seuhd.codeslop.cli.mutation.MutantStatus
import de.seuhd.codeslop.cli.mutation.MutationAdapter
import de.seuhd.codeslop.cli.mutation.MutationReport
import java.nio.file.Files
import java.nio.file.Path

/**
 * The shell sampler of `mutation/shell-sampler/`: `results.tsv` with the file, the line, the operator, the status, the
 * mutated line, and the failing tests separated by `|`, and an optional `tests.tsv` next to it with the file and the
 * name of every test.
 */
class ShellSamplerAdapter : MutationAdapter {
    override val tool = "shell-sampler"
    override val languages = setOf("shell")

    override fun parse(report: Path): MutationReport {
        val mutants =
            Files
                .readAllLines(
                    report
                ).filter { it.isNotBlank() }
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
                                .getOrNull(TESTS)
                                ?.split('|')
                                ?.filter { test -> test.isNotBlank() }
                                .orEmpty()
                    )
                }
        val testList = report.resolveSibling("tests.tsv")
        val tests =
            if (Files.isRegularFile(testList)) {
                Files.readAllLines(testList).filter { it.isNotBlank() }.map { it.substringAfter('\t') }
            } else {
                mutants.flatMap { it.killingTests }.distinct()
            }
        return MutationReport(tool, mutants, tests)
    }

    private fun status(value: String): MutantStatus =
        when (value) {
            "killed" -> MutantStatus.KILLED
            "survived" -> MutantStatus.SURVIVED
            else -> MutantStatus.INVALID
        }

    private companion object {
        const val MIN_FIELDS = 4
        const val STATUS = 3
        const val TESTS = 5
    }
}
