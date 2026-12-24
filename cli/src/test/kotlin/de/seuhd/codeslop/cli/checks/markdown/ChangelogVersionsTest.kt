package de.seuhd.codeslop.cli.checks.markdown

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.params.provider.ValueSource

/** Changelog versions in schemes other than SemVer, such as the CalVer of code-slop, and their order. */
class ChangelogVersionsTest {
    private fun lines(
        headings: List<String>,
        entries: List<String> = listOf("### Added", "", "- a")
    ): List<String> =
        buildList {
            addAll(listOf("# Changelog", ""))
            for (heading in headings) {
                addAll(listOf(heading, ""))
                addAll(entries)
                add("")
            }
        }

    private fun rows(
        lines: List<String>,
        lastUncheckedRelease: String? = null
    ): List<String> =
        ChangelogStructure(ChangelogSettings(lastUncheckedRelease)).check("CHANGELOG.md", lines).map { "${it.line}" }

    private fun check(headings: List<String>): List<String> = rows(lines(headings))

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
    @ValueSource(strings = ["1.0.0", "2026-11", "2026-11_rev1"])
    fun `a version twice fails at its second heading`(version: String) {
        assertThat(check(listOf(release(version), release(version)))).containsExactly("9")
    }

    @Test
    fun `versions without an order of their numbers follow the dates of their headings`() {
        assertThat(check(listOf(release("2026.11", "2026-01-01"), release("2026-10", "2026-02-01"))))
            .containsExactly("9")
        assertThat(check(listOf(release("2026.11", "2026-02-01"), release("2026-10", "2026-01-01")))).isEmpty()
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
    fun `the pattern accepts SemVer and CalVer versions`(version: String) {
        assertThat(check(listOf(release(version)))).isEmpty()
    }

    @Test
    fun `a yanked release keeps its marker after the date`() {
        assertThat(check(listOf("## [0.0.6] - 2026-11-30", "## [0.0.5] - 2026-11-29 [YANKED]"))).isEmpty()
        assertThat(check(listOf("## [0.0.5] [YANKED]"))).containsExactly("3")
    }

    @ParameterizedTest
    @ValueSource(strings = ["v1.0.0", "1.0.0 beta", "-1", "1..0", "Falcon"])
    fun `the pattern refuses a version that starts with a letter or holds a space or two marks in a row`(
        version: String
    ) {
        assertThat(check(listOf(release(version)))).containsExactly("3")
    }

    @Test
    fun `a heading that the check cannot read fails once`() {
        assertThat(check(listOf("## 1.0.0 - 2026-01-01", release("0.9.0", "2025-12-01")))).containsExactly("3")
        assertThat(check(listOf("## [1.0.0] - 2026-01-01 extra"))).containsExactly("3")
    }

    @Test
    fun `the last unchecked release and the older releases are unchecked, and its CalVer successors are checked`() {
        val intro = listOf("An intro.", "", "### Added", "", "- a")
        val all = lines(listOf(release("2026-11_rev1"), release("2026-11"), release("2026-10_rev2")), intro)

        assertThat(rows(all, "2026-11")).containsExactly("5")
        assertThat(rows(all)).containsExactly("5", "13", "21")
    }

    @Test
    fun `a heading that the check cannot read leaves the release below it checked`() {
        val found = rows(listOf("# Changelog", "", "## 2.0.0", "", "An intro."), "1.0.0")

        assertThat(found).containsExactly("3", "5")
    }

    @Test
    fun `the last unchecked release frees the order of the sections of old releases, but not of Unreleased`() {
        val unordered = listOf("### Fixed", "", "- a", "", "### Added", "", "- b")

        assertThat(rows(lines(listOf(release("1.0.0", "2026-01-31")), unordered), "1.0.0")).isEmpty()
        assertThat(rows(lines(listOf(release("1.1.0", "2026-02-01")), unordered), "1.0.0")).containsExactly("9")
        assertThat(rows(lines(listOf("## [Unreleased]"), unordered), "1.0.0")).containsExactly("9")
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
