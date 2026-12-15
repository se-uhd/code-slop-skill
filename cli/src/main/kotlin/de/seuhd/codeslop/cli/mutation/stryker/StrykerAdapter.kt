package de.seuhd.codeslop.cli.mutation.stryker

import de.seuhd.codeslop.cli.json.Json
import de.seuhd.codeslop.cli.mutation.Mutant
import de.seuhd.codeslop.cli.mutation.MutantStatus
import de.seuhd.codeslop.cli.mutation.MutationAdapter
import de.seuhd.codeslop.cli.mutation.MutationReport
import java.nio.file.Files
import java.nio.file.Path

/**
 * Reads the reports of StrykerJS and the other tools that write the mutation testing report schema:
 * `files.<path>.mutants[]` with `status`, `killedBy`, and `coveredBy`, which hold IDs of the tests in
 * `testFiles.<path>.tests[]`.
 */
class StrykerAdapter : MutationAdapter {
    override val tool = "stryker"
    override val languages = setOf("typescript")
    override val names = listOf("Stryker", "StrykerJS", "Stryker.NET")

    override fun parse(report: Path): MutationReport {
        val root = (Json.parse(Files.readString(report)) as? Map<*, *>).orEmpty()
        val names = testNames(root["testFiles"] as? Map<*, *>)
        val entries =
            (root["files"] as? Map<*, *>).orEmpty().flatMap { (path, file) ->
                ((file as? Map<*, *>)?.get("mutants") as? List<*>).orEmpty().filterIsInstance<Map<*, *>>().map {
                    path.toString() to it
                }
            }
        val mutants = entries.map { (path, mutant) -> mutant(path, mutant, names) }
        val tests = names.values.ifEmpty { mutants.flatMap { it.coveringTests } }.distinct()
        val unknown =
            when {
                entries.any { (_, it) -> it["status"] == "Killed" && ids(it["killedBy"]).isEmpty() } -> {
                    "a killed mutant in the report has no killedBy"
                }

                names.isEmpty() -> {
                    "the report does not list tests in testFiles"
                }

                else -> {
                    null
                }
            }
        return MutationReport(tool, mutants, tests, unknown)
    }

    private fun mutant(
        path: String,
        mutant: Map<*, *>,
        names: Map<String, String>
    ): Mutant {
        val start = ((mutant["location"] as? Map<*, *>)?.get("start") as? Map<*, *>)?.get("line") as? Long
        val killedBy = ids(mutant["killedBy"]).map { names[it] ?: it }
        val coveredBy = ids(mutant["coveredBy"]).map { names[it] ?: it }
        return Mutant(
            file = path,
            line = start?.toInt() ?: 0,
            mutator = mutant["mutatorName"]?.toString().orEmpty(),
            status = status(mutant["status"]?.toString()),
            killingTests = killedBy,
            coveringTests = (killedBy + coveredBy).distinct()
        )
    }

    private fun testNames(testFiles: Map<*, *>?): Map<String, String> =
        testFiles
            .orEmpty()
            .flatMap { (path, file) ->
                ((file as? Map<*, *>)?.get("tests") as? List<*>).orEmpty().filterIsInstance<Map<*, *>>().map {
                    it["id"].toString() to "$path: ${it["name"]}"
                }
            }.toMap()

    private fun ids(value: Any?): List<String> = (value as? List<*>).orEmpty().map { it.toString() }

    private fun status(value: String?): MutantStatus =
        when (value) {
            "Killed" -> MutantStatus.KILLED
            "Survived" -> MutantStatus.SURVIVED
            "NoCoverage" -> MutantStatus.NO_COVERAGE
            "Timeout" -> MutantStatus.TIMED_OUT
            else -> MutantStatus.INVALID
        }
}
