package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Detectors
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import java.nio.file.Path

/**
 * The detectors of a rule ID report it in the bad example of every profile entry for that rule ID, and nothing in the
 * good example. Each detector reports it in the bad example of at least one entry. `scan-tests` selects the profiles
 * for a test file as it does in a repository.
 */
class ProfileExamplesTest {
    @TempDir
    lateinit var work: Path

    @ParameterizedTest(name = "{0}")
    @MethodSource("examples")
    fun `the detectors find the bad example and pass the good one`(example: Example) {
        val scan = ExampleScan(PROFILES, Languages.all, CATALOG)

        val bad = scan.lines(work.resolve("bad"), example, "bad")
        val good = scan.lines(work.resolve("good"), example, "good")

        val header = example.profile.config.string("header")
        val first = 1 + (header?.lines()?.size ?: 0)
        val last = listOfNotNull(header, example.entry.string("bad")).sumOf { it.lines().size }
        assertThat(bad).describedAs("lines of the findings in the bad example").isNotEmpty().allSatisfy {
            assertThat(it).isBetween(first, last)
        }
        assertThat(good).describedAs("findings in the good example").isEmpty()
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("detectors")
    fun `each detector finds the bad example of an entry of its rule ID`(detector: Detector) {
        val scan = ExampleScan(PROFILES, Languages.all, CATALOG)
        val examples = EXAMPLES.filter { detector in it.detectors }

        assertThat(examples.withIndex().toList())
            .describedAs("entries of ${detector.rule} with a finding of ${detector.javaClass.simpleName}")
            .isNotEmpty()
            .anyMatch { [index, example] ->
                scan.lines(work.resolve("bad-$index"), example, "bad", listOf(detector)).isNotEmpty()
            }
    }

    @Test
    fun `the header of each profile with markers matches its markers`() {
        val marked = PROFILES.filter { it.kind == Profile.TESTS && it.markers.isNotEmpty() }

        assertThat(marked).isNotEmpty().allSatisfy { profile ->
            val header = profile.config.string("header").orEmpty()
            assertThat(profile.markers).describedAs(profile.id).anyMatch { it.containsMatchIn(header) }
        }
    }

    @Test
    fun `the example path of each language with test files is a test file of the language`() {
        val languages = Languages.all.filter { it.testPatterns.isNotEmpty() }

        assertThat(languages.map { it.id })
            .containsAll(PROFILES.filter { it.kind == Profile.TESTS }.map { it.language })
        assertThat(languages).allSatisfy { language ->
            val path = language.exampleTestPath.orEmpty()
            assertThat(language.testPatterns).describedAs(language.id).anyMatch { it.containsMatchIn(path) }
        }
    }

    companion object {
        private val RESOURCES = Resources.repository(Path.of(System.getProperty("user.dir")).parent)
        private val PROFILES = Profile.load(RESOURCES)
        private val CATALOG = Catalog.load(RESOURCES)

        private val EXAMPLES = Example.of(Detectors.all, PROFILES)

        @JvmStatic
        fun examples(): List<Example> = EXAMPLES

        @JvmStatic
        fun detectors(): List<Detector> = Detectors.all
    }
}
