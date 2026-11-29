package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.tests.Weakening
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `change-weakens-test` reads a threshold of a build file by the path of its keys, in XML, JSON, JavaScript, and YAML.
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
        before.forEach { (path, text) -> repository.write(path, text) }
        repository.commit()
        val after =
            mapOf(
                "pom.xml" to "0.90" to "0.80",
                "jest.config.js" to "branches: 80" to "branches: 70",
                "codecov.yml" to "80%" to "70%",
                ".nycrc" to "90,\n  \"version\": 3" to "85,\n  \"version\": 2",
                "stryker.config.json" to "50" to "40"
            )
        after.forEach { (change, new) ->
            repository.write(change.first, before.getValue(change.first).replace(change.second, new))
        }

        val violations = Weakening(repository.root, Config.EMPTY, "HEAD").violations(before.keys.toList())
        val messages = violations.map { it.message }

        assertThat(messages).containsExactlyInAnyOrder(
            "[change-weakens-test] The change lowers rules.rule.limit.minimum from 0.9 to 0.8.",
            "[change-weakens-test] The change lowers module.exports.coverageThreshold.global.branches from 80.0 to " +
                "70.0.",
            "[change-weakens-test] The change lowers coverage.status.project.default.target from 80.0 to 70.0.",
            "[change-weakens-test] The change lowers lines from 90.0 to 85.0.",
            "[change-weakens-test] The change lowers thresholds.break from 50.0 to 40.0."
        )
    }
}
