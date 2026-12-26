package de.seuhd.codeslop.cli.tests

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

/** The KDoc of a detector class, or else of its base class, starts with the rule ID that the detector reports. */
class DetectorDocsTest {
    private val sources =
        // code-slop: allow testing-implementation-details the KDoc of a detector names the rule ID of its findings
        // for the reader, and only the source holds the KDoc
        Path.of(System.getProperty("user.dir"), "src/main/kotlin/de/seuhd/codeslop/cli/tests/detectors")

    @Test
    fun `names at the start of the KDoc of each detector class the rule ID that the detector reports`() {
        val ids =
            Files
                .walk(sources)
                .use { paths -> paths.filter { it.toString().endsWith(".kt") }.toList() }
                .flatMap { firstIds(Files.readString(it)) }
                .toMap()

        val documented =
            Detectors.all.map { detector ->
                val type =
                    generateSequence<Class<*>>(detector.javaClass) { it.superclass }.firstOrNull { it.name in ids }
                Triple(detector.javaClass.simpleName, ids[type?.name], detector.rule)
            }

        assertThat(documented).isNotEmpty().allSatisfy { [name, id, rule] ->
            assertThat(id).describedAs(name).isEqualTo(rule)
        }
    }

    private fun firstIds(text: String): List<Pair<String, String?>> {
        val pack = PACKAGE.find(text)?.groupValues?.get(1) ?: return emptyList()
        return HEAD
            .findAll(text)
            .map { match ->
                val body = match.groupValues[1].trimStart { it.isWhitespace() || it == '*' }
                "$pack.${match.groupValues[2]}" to FIRST_ID.find(body)?.groupValues?.get(1)
            }.toList()
    }

    private companion object {
        val PACKAGE = Regex("""^package (\S+)""", RegexOption.MULTILINE)
        val HEAD =
            Regex(
                """(?m)^/\*\*((?:[^*]|\*(?!/))*)\*/\s*(?:@\w+(?:\([^)]*\))?\s+)*""" +
                    """(?:(?:abstract|open|internal|sealed)\s+)*class\s+(\w+)"""
            )
        val FIRST_ID = Regex("""^`([a-z0-9-]+)`""")
    }
}
