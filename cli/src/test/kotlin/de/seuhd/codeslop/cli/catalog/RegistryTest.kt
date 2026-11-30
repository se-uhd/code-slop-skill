package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.mutation.MutationAdapter
import de.seuhd.codeslop.cli.mutation.MutationAdapters
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Detectors
import de.seuhd.codeslop.cli.writing.WritingDetector
import de.seuhd.codeslop.cli.writing.WritingDetectors
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.lang.reflect.Modifier
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString

/** Every concrete detector and adapter in the classes of the CLI is a registered service. */
class RegistryTest {
    private val classes: Path =
        Path.of(
            Detector::class.java.protectionDomain.codeSource.location
                .toURI()
        )

    private fun implementations(type: Class<*>): Set<String> =
        Files
            .walk(classes)
            .use { paths -> paths.filter { it.toString().endsWith(".class") }.toList() }
            .asSequence()
            .map {
                classes
                    .relativize(it)
                    .invariantSeparatorsPathString
                    .removeSuffix(".class")
                    .replace('/', '.')
            }.filter { '$' !in it }
            .map { Class.forName(it, false, type.classLoader) }
            .filter { type.isAssignableFrom(it) && !it.isInterface && !Modifier.isAbstract(it.modifiers) }
            .map { it.name }
            .toSet()

    @ParameterizedTest
    @ValueSource(strings = ["detector", "language", "mutation", "writing"])
    fun `registers every implementation as a service`(kind: String) {
        val (type, registered) =
            when (kind) {
                "detector" -> Detector::class.java to Detectors.all
                "language" -> LanguageAdapter::class.java to Languages.all
                "writing" -> WritingDetector::class.java to WritingDetectors.all
                else -> MutationAdapter::class.java to MutationAdapters.all
            }

        assertThat(registered.map { it.javaClass.name }).containsExactlyInAnyOrderElementsOf(implementations(type))
    }
}
