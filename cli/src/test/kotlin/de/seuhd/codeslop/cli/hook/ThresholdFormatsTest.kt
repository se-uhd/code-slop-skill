package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.support.words
import de.seuhd.codeslop.cli.tests.Weakening
import de.seuhd.codeslop.cli.util.GitTree
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.nio.file.Files
import java.nio.file.Path

/**
 * `workaround` finds a threshold in a build file by its key path, in XML, JSON, JavaScript, YAML, and properties.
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
            "package.json" to "{ \"jest\": { \"coverageThreshold\": { \"global\": { \"lines\": 90 } } } }\n",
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
                "package.json" to "90" to "85",
                "stryker.config.json" to "50" to "40"
            )
        after.forEach { [change, new] ->
            repository.write(change.first, before.getValue(change.first).replace(change.second, new))
        }

        val issues =
            Weakening(repository.root, Config.EMPTY, GitTree(repository.root, "HEAD")).issues(before.keys.toList())
        val lowered =
            mapOf(
                "pom.xml" to listOf("rules.rule.limit.minimum", "0.9", "0.8"),
                "jest.config.js" to listOf("module.exports.coverageThreshold.global.branches", "80.0", "70.0"),
                "codecov.yml" to listOf("coverage.status.project.default.target", "80.0", "70.0"),
                ".nycrc" to listOf("lines", "90.0", "85.0"),
                "package.json" to listOf("jest.coverageThreshold.global.lines", "90.0", "85.0"),
                "stryker.config.json" to listOf("thresholds.break", "50.0", "40.0")
            )

        assertThat(issues.map { it.kind }).containsOnly("lowered-threshold")
        assertThat(issues.map { it.path }).containsExactlyInAnyOrderElementsOf(lowered.keys)
        assertThat(issues).allSatisfy {
            assertThat(it.message.words()).containsSubsequence(lowered.getValue(it.path))
        }
    }

    private fun kinds(
        path: String,
        before: String,
        after: String
    ): List<String> {
        val repository = Repository(Files.createTempDirectory(work, "repo"))
        repository.write(path, before)
        repository.commit()
        repository.write(path, after)
        return Weakening(repository.root, Config.EMPTY, GitTree(repository.root, "HEAD")).issues(listOf(path)).map {
            it.kind
        }
    }

    @ParameterizedTest
    @CsvSource(
        "build.gradle.kts, minimum = 90, // minimum = 90",
        "build.gradle.kts, minimum = 90, /* minimum = 90 */",
        "build.gradle, minimum = 90, // minimum = 90",
        "build.gradle, minimum = 90, /* minimum = 90 */",
        "gradle.properties, minimum=90, #minimum=90",
        "gradle.properties, minimum=90, ! minimum=90",
        "pom.xml, <minimum>90</minimum>, <!-- <minimum>90</minimum> -->",
        "jest.config.js, coverageThreshold: 90, // coverageThreshold: 90",
        "jest.config.json, '\"coverageThreshold\": 90', '// \"coverageThreshold\": 90'",
        ".nycrc.json, '\"lines\": 90', '/* \"lines\": 90 */'",
        "codecov.yml, coverage.target: 90, # coverage.target: 90"
    )
    fun `counts a threshold in a comment as removed, also beside a lower one`(
        path: String,
        set: String,
        comment: String
    ) {
        val lower = set.replace("90", "10")

        assertThat(kinds(path, "$set\n", "$comment\n")).containsExactly("lowered-threshold")
        assertThat(kinds(path, "$set\n", "$comment\n$lower\n")).containsExactly("lowered-threshold")
        assertThat(kinds(path, "$comment\n$set\n", "$set\n")).isEmpty()
    }

    @ParameterizedTest
    @CsvSource(
        "codecov.yml, 'flag_management:\n  individual_flags:\n    - statuses:\n        - target: 90%\n'",
        ".github/.codecov.yml, 'coverage.status.project.default.target: 90%\n'",
        ".codecov.yaml, 'coverage.status.project.default.target: 90%\n'",
        "package.json, '{ \"nyc\": { \"branches\": 90 } }\n'",
        "package.json, '{ \"scripts\": { \"test\": \"vitest run --coverage --coverage.thresholds.lines=90\" } }\n'",
        ".nycrc, '{ \"functions\": 90 }\n'",
        "nyc.config.js, 'module.exports = { statements: 90 }\n'",
        ".c8rc.json, '{ \"lines\": 90 }\n'",
        "package.json, '{ \"c8\": { \"lines\": 90 } }\n'",
        "stryker.conf.json, '{ \"thresholds\": { \"break\": 90 } }\n'",
        ".stryker.conf.json, '{ \"thresholds\": { \"break\": 90 } }\n'",
        ".stryker.config.json, '{ \"thresholds\": { \"break\": 90 } }\n'",
        "package.json, '{ \"jest\": { \"coverageThreshold\": { \"./src/\": { \"branches\": 90 } } } }\n'",
        "stryker.config.mjs, 'const config = { thresholds: { break: 90 } }\nexport default config\n'",
        "vite.config.ts, 'export default { test: { coverage: { thresholds: { lines: 90 } } } }\n'",
        "vitest.config.ts, 'export default { test: { coverage: { thresholds: { lines: 90 } } } }\n'"
    )
    fun `finds a lowered threshold below each documented key of a tool`(
        path: String,
        text: String
    ) {
        assertThat(kinds(path, text, text.replace("90", "10"))).containsExactly("lowered-threshold")
    }

    @ParameterizedTest
    @CsvSource(
        "build.gradle, url 'https://a.example/x'; minimum = 90",
        "build.gradle, exclude \"**/*.kt\"; minimum = 90",
        $$"build.gradle, a = \"${files(\"x/*.jar\")}\"; minimum = 90",
        $$"build.gradle, a = \"\"\"${files(\"\"\"x/*.jar\"\"\")}\"\"\"; minimum = 90",
        "build.gradle, 'text = \"\"\"\\n/*\\n\"\"\"; minimum = 90'",
        "build.gradle, 'text = ''''''\\n/*\\n''''''; minimum = 90'",
        "build.gradle, 'b = url.replaceAll(/\\/*$/, x); minimum = 90'",
        "build.gradle, 'b = url.replaceAll($/\\n\\/*x/$, y); minimum = 90 /* y */'",
        "build.gradle.kts, url(\"https://a.example/x\"); minimum = 90",
        "codecov.yml, '{ flag: a#b, coverage.target: 90 }'"
    )
    fun `reads a threshold after a text that holds the start of a comment`(
        path: String,
        line: String
    ) {
        val text = line.replace("\\n", "\n") + "\n"

        assertThat(kinds(path, text, text.replace("90", "10"))).containsExactly("lowered-threshold")
    }

    @ParameterizedTest
    @CsvSource(
        "codecov.yml, 'coverage:\n  precision: 2\n'",
        "codecov.yml, 'coverage:\n  range: 70...100\n'",
        "codecov.yml, 'coverage:\n  status:\n    project:\n      default:\n        threshold: 1%\n'",
        "codecov.yml, 'flag_management:\n  default_rules:\n    statuses:\n      - threshold: 1%\n'",
        "stryker.config.json, '{ \"thresholds\": { \"high\": 80, \"low\": 70 } }\n'",
        "vitest.config.ts, 'export default { test: { coverage: { processingConcurrency: 4 } } }\n'",
        "package.json, '{ \"devDependencies\": { \"karma-coverage\": \"2.2.1\" } }\n'",
        "pom.xml, '<properties><coverage.version>1.9</coverage.version></properties>\n'",
        "pom.xml, '<properties><version.coverage>1.9</version.coverage></properties>\n'",
        "gradle.properties, 'coveragePluginVersion=1.9\n'",
        "gradle.properties, 'versions.coverage=1.9\n'",
        "build.gradle, 'a = $/C:\\/$\n// minimum = 90\nb = $/x/$\n'",
        "jest.config.js, 'module.exports = { slowTestThreshold: 10 }\n'",
        "build.gradle, 'dependencies {\n  testImplementation \"org.scoverage:scalac-scoverage-runtime:2.1.0\"\n}\n'",
        "build.gradle.kts, 'dependencies {\n  testRuntimeOnly(\"org.example:coverage-agent:1.0.750\")\n}\n'"
    )
    fun `counts no number that is not a minimum as a threshold`(
        path: String,
        text: String
    ) {
        assertThat(kinds(path, text.replace("\\n", "\n"), "x: 1\n")).isEmpty()
    }
}
