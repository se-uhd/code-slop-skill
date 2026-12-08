package de.seuhd.codeslop.cli.mutation.gremlins

import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.mutation.Mutant
import de.seuhd.codeslop.cli.mutation.MutantStatus
import de.seuhd.codeslop.cli.mutation.MutationAdapter
import de.seuhd.codeslop.cli.mutation.MutationReport
import java.nio.file.Files
import java.nio.file.Path

/**
 * Gremlins for Go: the JSON file of `gremlins unleash --output`, with `files[].mutations[]` of `line`, `type`, and
 * `status`. The report of Gremlins does not name the tests, so it cannot tell which tests kill no mutant.
 */
class GremlinsAdapter : MutationAdapter {
    override val tool = "gremlins"
    override val languages = setOf("go")

    override fun parse(report: Path): MutationReport {
        val text =
            Files
                .readString(report)
                .lines()
                .filterNot { it.trimStart().startsWith("//") }
                .joinToString("\n")
        val root = (Json.parse(text) as? Map<*, *>).orEmpty()
        val mutants =
            (root["files"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>().flatMap { file ->
                (file["mutations"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>().map {
                    Mutant(
                        file = file["file_name"]?.toString().orEmpty(),
                        line = (it["line"] as? Long)?.toInt() ?: 0,
                        mutator = it["type"]?.toString().orEmpty(),
                        status = status(it["status"]?.toString())
                    )
                }
            }
        return MutationReport(tool, mutants, emptyList(), "Gremlins does not name the tests that kill a mutant")
    }

    private fun status(value: String?): MutantStatus =
        when (value) {
            "KILLED" -> MutantStatus.KILLED
            "LIVED" -> MutantStatus.SURVIVED
            "NOT COVERED" -> MutantStatus.NO_COVERAGE
            "TIMED OUT" -> MutantStatus.TIMED_OUT
            else -> MutantStatus.INVALID
        }
}
