package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.mutation.MutationAdapter
import de.seuhd.codeslop.cli.mutation.MutationAdapters
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Detectors
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.lang.reflect.Modifier
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString

/**
 * Every concrete detector and adapter class of the CLI is registered as a service, except `CommentLanguage`, whose
 * instances are the rows of `CommentLanguages`.
 */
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
    @ValueSource(strings = ["detector", "language", "mutation"])
    fun `registers every implementation as a service`(kind: String) {
        val (type, registered) =
            when (kind) {
                "detector" -> Detector::class.java to Detectors.all
                "language" -> LanguageAdapter::class.java to Languages.all
                else -> MutationAdapter::class.java to MutationAdapters.all
            }

        val names = registered.map { it.javaClass.name }.distinct()

        assertThat(names).containsExactlyInAnyOrderElementsOf(implementations(type))
    }
}
