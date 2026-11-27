package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.Detectors
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.TestFiles
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.TestFactory
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** Each detector finds its rule in the bad example of its profile and nothing in the good example. */
class ProfileExamplesTest {
    @TempDir
    lateinit var work: Path

    private val profiles = Profile.load(Resources.repository(Path.of(System.getProperty("user.dir")).parent))

    @TestFactory
    fun `the detectors find the bad examples and pass the good ones`(): List<DynamicTest> =
        Detectors.all.filter { it.profile != Detector.ANY }.map { detector ->
            DynamicTest.dynamicTest("${detector.profile} ${detector.rule} ${detector.javaClass.simpleName}") {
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
        }

    private fun hits(
        detector: Detector,
        entry: Config,
        example: String
    ): Int {
        val repository = Repository(work.resolve("${detector.javaClass.simpleName}-$example"))
        val language = Languages.byId(detector.profile.substringBefore('/'))!!
        val path = PATHS.getValue(language.id)
        repository.write(path, entry.string(example)!!)
        entry.string("production")?.let { repository.write(entry.string("production-path")!!, it) }
        val context = ScanContext(repository.root, Config.EMPTY, TestFiles(Config.EMPTY), profiles)
        return detector.detect(SourceFile(path, language, entry.string(example)!!), context).size
    }

    private companion object {
        val PATHS =
            mapOf(
                "kotlin" to "src/test/kotlin/ExampleTest.kt",
                "go" to "example_test.go",
                "typescript" to "example.test.ts",
                "swift" to "Tests/ExampleTests.swift",
                "shell" to "example.bats"
            )
    }
}
