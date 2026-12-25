package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.catalog.Catalog
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

/** The KDoc of a detector class that starts with a rule ID names the rule ID that the detectors of the class report. */
class DetectorDocsTest {
    private val sources =
        // code-slop: allow testing-implementation-details the KDoc of a detector names the rule ID of its findings
        // for the reader, and only the source holds the KDoc
        Path.of(System.getProperty("user.dir"), "src/main/kotlin/de/seuhd/codeslop/cli")

    @Test
    fun `names in the KDoc of each detector class the rule ID that its detectors report`() {
        val ids = Catalog.bundled.ids
        val named =
            Files
                .walk(sources)
                .use { paths -> paths.filter { it.toString().endsWith(".kt") }.toList() }
                .flatMap {
                    heads(Files.readString(it))
                }.filter { [_, id] -> id in ids }

        val reported =
            named
                .associate { [name, id] ->
                    val type = Class.forName(name)
                    "$name: $id" to
                        Detectors.all
                            .filter(type::isInstance)
                            .map { it.rule }
                            .distinct()
                }.filterValues { it.isNotEmpty() }

        assertThat(reported).isNotEmpty().allSatisfy { head, rules ->
            assertThat(rules).containsExactly(head.substringAfter(": "))
        }
    }

    private fun heads(text: String): List<Pair<String, String>> {
        val pack = PACKAGE.find(text)?.groupValues?.get(1) ?: return emptyList()
        return HEAD
            .findAll(text)
            .mapNotNull { match ->
                val body = match.groupValues[1].trimStart { it.isWhitespace() || it == '*' }
                FIRST_ID.find(body)?.let { "$pack.${match.groupValues[2]}" to it.groupValues[1] }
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
