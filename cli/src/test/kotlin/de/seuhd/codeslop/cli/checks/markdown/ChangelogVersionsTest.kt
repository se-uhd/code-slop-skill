package de.seuhd.codeslop.cli.checks.markdown

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource

/** The versions of a changelog in other schemes than SemVer, such as the CalVer of code-slop, and their order. */
class ChangelogVersionsTest {
    private fun check(
        headings: List<String>,
        entry: String = "    changelog: true\n"
    ): List<String> {
        val yaml = "lineLength: 120\nfiles:\n  - path: CHANGELOG.md\n    source: \"test\"\n$entry"
        val body = headings.flatMap { listOf(it, "", "### Added", "", "- a", "") }
        return MarkdownLimits
            .parse(yaml, "limits.yml")
            .check(mapOf("CHANGELOG.md" to listOf("# Changelog", "") + body))
            .map { "${it.line}" }
    }

    private fun release(
        version: String,
        date: String = "2026-11-29"
    ) = "## [$version] - $date"

    @ParameterizedTest(name = "{0} above {1}")
    @MethodSource("ordered")
    fun `a newer version above an older one passes, and the reverse order fails at the lower heading`(
        newer: String,
        older: String
    ) {
        assertThat(check(listOf(release(newer), release(older)))).describedAs("$newer above $older").isEmpty()
        assertThat(
            check(listOf(release(older), release(newer)))
        ).describedAs("$older above $newer").containsExactly("9")
    }

    @ParameterizedTest
    @ValueSource(strings = ["1.0.0", "2026-11", "2026-11_rev1", "Falcon"])
    fun `a version twice fails at its second heading`(version: String) {
        val names = "    changelog:\n      versionPattern: '[0-9A-Za-z._-]+'\n"

        assertThat(check(listOf(release(version), release(version)), names)).containsExactly("9")
    }

    @Test
    fun `versions without an order of their numbers follow the dates of their headings`() {
        val names = "    changelog:\n      versionPattern: '[A-Z][a-z]+|\\d+[.-]\\d+'\n"
        val falcon = release("Falcon", "2026-02-01")
        val eagle = release("Eagle", "2026-01-01")

        assertThat(check(listOf(falcon, eagle), names)).isEmpty()
        assertThat(check(listOf(eagle, falcon), names)).containsExactly("9")
        assertThat(check(listOf(release("Falcon"), release("Eagle")), names)).isEmpty()
        assertThat(check(listOf(release("2026.11", "2026-01-01"), release("2026-10", "2026-02-01")), names))
            .containsExactly("9")
        assertThat(check(listOf(release("2026.11", "2026-02-01"), release("2026-10", "2026-01-01")), names)).isEmpty()
    }

    @Test
    fun `Unreleased stays above every release, and only once`() {
        assertThat(check(listOf("## [Unreleased]", release("2026-11")))).isEmpty()
        assertThat(check(listOf(release("2026-11"), "## [Unreleased]"))).containsExactly("9")
        assertThat(check(listOf("## [Unreleased]", "## [Unreleased]"))).containsExactly("9")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "2026-11", "2026-11_rev1", "2026.11.1", "26.04", "1.0.0", "1.0.0-rc.1", "1.0.0+build.5",
            "1.0.0-beta.2+exp.sha.5114f85"
        ]
    )
    fun `the default pattern accepts SemVer and CalVer versions`(version: String) {
        assertThat(check(listOf(release(version)))).isEmpty()
    }

    @Test
    fun `a yanked release keeps its marker after the date`() {
        assertThat(check(listOf("## [0.0.6] - 2026-11-30", "## [0.0.5] - 2026-11-29 [YANKED]"))).isEmpty()
        assertThat(check(listOf("## [0.0.5] [YANKED]"))).containsExactly("3")
    }

    @ParameterizedTest
    @ValueSource(strings = ["v1.0.0", "1.0.0 beta", "-1", "1..0"])
    fun `the default pattern refuses a version that starts with a letter or holds a space or two marks in a row`(
        version: String
    ) {
        assertThat(check(listOf(release(version)))).containsExactly("3")
    }

    @Test
    fun `a version that versionPattern does not match fails, and a heading that the check cannot read fails once`() {
        val semver = "    changelog:\n      versionPattern: '\\d+\\.\\d+\\.\\d+'\n"

        assertThat(check(listOf(release("2026-11")), semver)).containsExactly("3")
        assertThat(check(listOf(release("1.2.3")), semver)).isEmpty()
        assertThat(check(listOf("## 1.0.0 - 2026-01-01", release("0.9.0", "2025-12-01")))).containsExactly("3")
        assertThat(check(listOf("## [1.0.0] - 2026-01-01 extra"))).containsExactly("3")
    }

    @Test
    fun `an invalid versionPattern fails with the entry and the key`() {
        assertThatThrownBy {
            check(listOf(release("1.0.0")), "    changelog:\n      versionPattern: '[a-'\n")
        }.isInstanceOf(IllegalArgumentException::class.java).hasMessageContainingAll("entry 1", "versionPattern")
    }

    @Test
    fun `the last release before the cap, the release after which sentences count, and its CalVer successors`() {
        val long = { version: String -> listOf(release(version), "", "### Added", "", "- a\n  b\n  c", "") }
        val lines =
            buildList {
                addAll(listOf("# Changelog", ""))
                addAll(long("2026-11_rev1"))
                addAll(long("2026-11"))
                addAll(long("2026-10_rev2"))
            }
        val yaml = { key: String, value: String ->
            "lineLength: 120\nfiles:\n  - path: CHANGELOG.md\n    source: \"test\"\n    changelog:\n" +
                "      maxBulletLines: 2\n      $key: \"$value\"\n"
        }
        val split = lines.flatMap { it.split("\n") }
        val capped =
            MarkdownLimits.parse(yaml("lastReleaseBeforeCap", "2026-11"), "limits.yml").check(
                mapOf("CHANGELOG.md" to split)
            )
        val sentences =
            buildList {
                addAll(listOf("# Changelog", ""))
                addAll(listOf(release("2026-11_rev1"), "", "### Added", "", "- One. Two.", ""))
                addAll(listOf(release("2026-11"), "", "### Added", "", "- One. Two.", ""))
            }
        val counted =
            MarkdownLimits
                .parse(
                    "lineLength: 120\nfiles:\n  - path: CHANGELOG.md\n    source: \"test\"\n    changelog:\n" +
                        "      maxBulletSentences: 1\n      sentencesAfter: \"2026-11\"\n",
                    "limits.yml"
                ).check(mapOf("CHANGELOG.md" to sentences))

        assertThat(capped.map { it.line }).containsExactly(7)
        assertThat(counted.map { it.line }).containsExactly(7)
    }

    @Test
    fun `the cap of a release with a code name follows the date of the configured release`() {
        val long = { heading: String -> listOf(heading, "", "### Added", "", "- a", "  b", "  c", "") }
        val lines =
            buildList {
                addAll(listOf("# Changelog", ""))
                addAll(long(release("Falcon", "2026-03-01")))
                addAll(long(release("Eagle", "2026-02-01")))
                addAll(long(release("Dove", "2026-01-01")))
            }
        val yaml =
            "lineLength: 120\nfiles:\n  - path: CHANGELOG.md\n    source: \"test\"\n    changelog:\n" +
                "      maxBulletLines: 2\n      lastReleaseBeforeCap: \"Eagle\"\n      versionPattern: '[A-Z][a-z]+'\n"

        val found = MarkdownLimits.parse(yaml, "limits.yml").check(mapOf("CHANGELOG.md" to lines))

        assertThat(found.map { it.line }).containsExactly(7)
    }

    @Test
    fun `a heading that the check cannot read caps no bullet below it`() {
        val lines = listOf("# Changelog", "", "## 2.0.0", "", "### Added", "", "- a", "  b", "  c")
        val yaml =
            "lineLength: 120\nfiles:\n  - path: CHANGELOG.md\n    source: \"test\"\n    changelog:\n" +
                "      maxBulletLines: 2\n      lastReleaseBeforeCap: \"1.0.0\"\n"

        assertThat(MarkdownLimits.parse(yaml, "limits.yml").check(mapOf("CHANGELOG.md" to lines)).map { it.line })
            .containsExactly(3)
    }

    @Test
    fun `the record date frees the order of the sections of old releases, but not of Unreleased`() {
        val unordered = { heading: String ->
            listOf(heading, "", "### Fixed", "", "- a", "", "### Added", "", "- b", "")
        }
        val yaml =
            "lineLength: 120\nfiles:\n  - path: CHANGELOG.md\n    source: \"test\"\n    changelog:\n" +
                "      recordDate: 2026-01-31\n"
        val check = { lines: List<String> ->
            MarkdownLimits.parse(yaml, "limits.yml").check(mapOf("CHANGELOG.md" to lines)).map { it.line }
        }

        assertThat(check(listOf("# Changelog", "") + unordered(release("1.0.0", "2026-01-31")))).isEmpty()
        assertThat(check(listOf("# Changelog", "") + unordered(release("1.1.0", "2026-02-01")))).containsExactly(9)
        assertThat(check(listOf("# Changelog", "") + unordered("## [Unreleased]"))).containsExactly(9)
    }

    companion object {
        @JvmStatic
        fun ordered(): List<Arguments> =
            listOf(
                Arguments.of("1.1.0", "1.0.0"),
                Arguments.of("2.0.0", "1.10.10"),
                Arguments.of("1.0.10", "1.0.9"),
                Arguments.of("1.0.0", "1.0.0-rc.1"),
                Arguments.of("1.0.0-rc.1", "1.0.0-beta.11"),
                Arguments.of("1.0.0-beta.11", "1.0.0-beta.2"),
                Arguments.of("1.0.0-beta.2", "1.0.0-beta"),
                Arguments.of("1.0.0-beta", "1.0.0-alpha.beta"),
                Arguments.of("1.0.0-alpha.beta", "1.0.0-alpha.1"),
                Arguments.of("1.0.0-alpha.1", "1.0.0-alpha"),
                Arguments.of("1.0.0-alpha.10", "1.0.0-alpha.9"),
                Arguments.of("1.0.1", "1.0.0+build.9"),
                Arguments.of("2026-11_rev1", "2026-11"),
                Arguments.of("2026-11_rev10", "2026-11_rev9"),
                Arguments.of("2026-12", "2026-11_rev3"),
                Arguments.of("2027-01", "2026-12"),
                Arguments.of("2026.11.1", "2026.11.0"),
                Arguments.of("26.10", "26.04"),
                Arguments.of("2026-11", "1.0.0")
            )
    }
}
