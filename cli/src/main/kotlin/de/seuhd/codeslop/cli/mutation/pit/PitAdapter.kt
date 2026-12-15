package de.seuhd.codeslop.cli.mutation.pit

import de.seuhd.codeslop.cli.mutation.Mutant
import de.seuhd.codeslop.cli.mutation.MutantStatus
import de.seuhd.codeslop.cli.mutation.MutationAdapter
import de.seuhd.codeslop.cli.mutation.MutationReport
import org.w3c.dom.Element
import java.nio.file.Path
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Reads `mutations.xml`, the XML report of PIT. With `fullMutationMatrix`, `killingTests` and `succeedingTests` list
 * every test that ran on a mutant, separated by `|`. Without it, `killingTest` names only the first killing test.
 */
class PitAdapter : MutationAdapter {
    override val tool = "pit"
    override val languages = setOf("kotlin")
    override val names = listOf("PIT", "pitest")
    override val modes get() = TargetsCommand.modes

    override fun parse(report: Path): MutationReport {
        val factory = DocumentBuilderFactory.newInstance()
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        val document = factory.newDocumentBuilder().parse(report.toFile())
        val elements = document.getElementsByTagName("mutation")
        val mutants = (0 until elements.length).map { mutant(elements.item(it) as Element) }
        val tests = mutants.flatMap { it.killingTests + it.coveringTests }.distinct()
        val matrix = document.getElementsByTagName("succeedingTests").length > 0 || elements.length == 0
        return MutationReport(tool, mutants, tests, NO_MATRIX.takeIf { !matrix })
    }

    private fun mutant(element: Element): Mutant {
        val killing = tests(element, "killingTests").ifEmpty { tests(element, "killingTest") }
        val succeeding = tests(element, "succeedingTests")
        val mutatedClass = text(element, "mutatedClass")
        val packageName = mutatedClass.substringBeforeLast('.', "").replace('.', '/')
        val file = listOf(packageName, text(element, "sourceFile")).filter { it.isNotEmpty() }.joinToString("/")
        return Mutant(
            file = file,
            line = text(element, "lineNumber").toIntOrNull() ?: 0,
            mutator = text(element, "mutator").substringAfterLast('.'),
            status = status(element.getAttribute("status")),
            killingTests = killing,
            coveringTests = (killing + succeeding).distinct(),
            unit = mutatedClass.ifEmpty { null },
            testsRun = element.getAttribute("numberOfTestsRun").toIntOrNull() ?: 0
        )
    }

    private fun status(value: String): MutantStatus =
        when (value) {
            "KILLED" -> MutantStatus.KILLED
            "SURVIVED" -> MutantStatus.SURVIVED
            "NO_COVERAGE" -> MutantStatus.NO_COVERAGE
            "TIMED_OUT", "MEMORY_ERROR" -> MutantStatus.TIMED_OUT
            else -> MutantStatus.INVALID
        }

    private fun text(
        element: Element,
        tag: String
    ): String =
        element
            .getElementsByTagName(tag)
            .item(0)
            ?.textContent
            ?.trim()
            .orEmpty()

    private fun tests(
        element: Element,
        tag: String
    ): List<String> = text(element, tag).split('|').map { it.trim() }.filter { it.isNotEmpty() }

    private companion object {
        const val NO_MATRIX =
            "the report has no succeedingTests, so PIT ran without fullMutationMatrix and names at most one killing " +
                "test per mutant"
    }
}
