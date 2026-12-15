package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.tests.Detectors
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import java.nio.file.Path

/**
 * Each detector reports its rule in the bad example of every profile entry for that rule, and nothing in the good
 * example. The scanner selects the profiles for a test file as it does in a repository.
 */
class ProfileExamplesTest {
    @TempDir
    lateinit var work: Path

    @ParameterizedTest(name = "{0}")
    @MethodSource("examples")
    fun `the detector finds the bad example and passes the good one`(example: Example) {
        val scan = ExampleScan(PROFILES, Languages.all, CATALOG)

        val bad = scan.lines(work.resolve("bad"), example, "bad")
        val good = scan.lines(work.resolve("good"), example, "good")

        assertThat(bad).describedAs("findings in the bad example").isNotEmpty()
        assertThat(good).describedAs("findings in the good example").isEmpty()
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
    fun `the example path of each language with a profile of tests is a test file of the language`() {
        val languages = PROFILES.filter { it.kind == Profile.TESTS }.map { it.language }.toSet()

        assertThat(Languages.all.filter { it.id in languages }).hasSameSizeAs(languages).allSatisfy { language ->
            val path = language.exampleTestPath.orEmpty()
            assertThat(language.testPatterns).describedAs(language.id).anyMatch { it.containsMatchIn(path) }
        }
    }

    companion object {
        private val RESOURCES = Resources.repository(Path.of(System.getProperty("user.dir")).parent)
        private val PROFILES = Profile.load(RESOURCES)
        private val CATALOG = Catalog.load(RESOURCES)

        @JvmStatic
        fun examples(): List<Example> = Example.of(Detectors.all, PROFILES)
    }
}
