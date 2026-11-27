package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Detectors
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.TestFiles
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import java.nio.file.Files
import java.nio.file.Path

/** Each detector finds its rule in the bad example of its profile and nothing in the good example. */
class ProfileExamplesTest {
    @TempDir
    lateinit var work: Path

    private val profiles = Profile.load(Resources.repository(Path.of(System.getProperty("user.dir")).parent))

    @ParameterizedTest(name = "{0}")
    @MethodSource("detectors")
    fun `the detector finds the bad example and passes the good one`(detector: Detector) {
        val entry =
            profiles
                .first { it.id == detector.profile }
                .config
                .tables("rule")
                .first { it.string("id") == detector.rule }

        val bad = hits(detector, entry, "bad")
        val good = hits(detector, entry, "good")

        assertThat(bad).describedAs("hits in the bad example").isPositive()
        assertThat(good).describedAs("hits in the good example").isZero()
    }

    private fun hits(
        detector: Detector,
        entry: Config,
        example: String
    ): Int {
        val root = work.resolve("${detector.javaClass.simpleName}-$example")
        val language = Languages.byId(detector.profile.substringBefore('/'))!!
        val path = PATHS.getValue(language.id)
        val files =
            listOfNotNull(
                path to entry.string(example)!!,
                entry.string("production-path")?.let {
                    it to
                        entry.string("production")!!
                }
            )
        files.forEach { (file, text) ->
            Files.createDirectories(root.resolve(file).parent)
            Files.writeString(root.resolve(file), text)
        }
        val context = ScanContext(root, Config.EMPTY, TestFiles(Config.EMPTY), profiles, files.map { it.first })
        return detector.detect(SourceFile(path, language, entry.string(example)!!), context).size
    }

    companion object {
        @JvmStatic
        fun detectors(): List<Detector> = Detectors.all.filter { it.profile != Detector.ANY }

        private val PATHS =
            mapOf(
                "kotlin" to "src/test/kotlin/ExampleTest.kt",
                "go" to "example_test.go",
                "typescript" to "example.test.ts",
                "swift" to "Tests/ExampleTests.swift",
                "shell" to "example.bats"
            )
    }
}
