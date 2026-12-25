package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.words
import de.seuhd.codeslop.cli.tests.Weakening
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `workaround` finds a threshold in a build file by its key path, in XML, JSON, JavaScript, and YAML.
 */
class ThresholdFormatsTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work.resolve("repo")) }

    private val before =
        mapOf(
            "pom.xml" to "<rules>\n  <rule>\n    <limit><minimum>0.90</minimum></limit>\n  </rule>\n</rules>\n",
            "jest.config.js" to
                "module.exports = {\n  coverageThreshold: { global: { lines: 90, branches: 80 } },\n}\n",
            "codecov.yml" to "coverage:\n  status:\n    project:\n      default:\n        target: 80%\n",
            ".nycrc" to "{\n  \"check-coverage\": true,\n  \"lines\": 90,\n  \"version\": 3\n}\n",
            "stryker.config.json" to "{\n  \"thresholds\": { \"high\": 80, \"low\": 60, \"break\": 50 }\n}\n"
        )

    @Test
    fun `finds a lowered threshold in an element, a nested key, and an indented key`() {
        before.forEach { [path, text] -> repository.write(path, text) }
        repository.commit()
        val after =
            mapOf(
                "pom.xml" to "0.90" to "0.80",
                "jest.config.js" to "branches: 80" to "branches: 70",
                "codecov.yml" to "80%" to "70%",
                ".nycrc" to "90,\n  \"version\": 3" to "85,\n  \"version\": 2",
                "stryker.config.json" to "50" to "40"
            )
        after.forEach { [change, new] ->
            repository.write(change.first, before.getValue(change.first).replace(change.second, new))
        }

        val issues = Weakening(repository.root, Config.EMPTY, "HEAD").issues(before.keys.toList())
        val lowered =
            mapOf(
                "pom.xml" to listOf("rules.rule.limit.minimum", "0.9", "0.8"),
                "jest.config.js" to listOf("module.exports.coverageThreshold.global.branches", "80.0", "70.0"),
                "codecov.yml" to listOf("coverage.status.project.default.target", "80.0", "70.0"),
                ".nycrc" to listOf("lines", "90.0", "85.0"),
                "stryker.config.json" to listOf("thresholds.break", "50.0", "40.0")
            )

        assertThat(issues.map { it.kind }).containsOnly("lowered-threshold")
        assertThat(issues.map { it.path }).containsExactlyInAnyOrderElementsOf(lowered.keys)
        assertThat(issues).allSatisfy {
            assertThat(it.message.words()).containsSubsequence(lowered.getValue(it.path))
        }
    }
}
