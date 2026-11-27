package de.seuhd.codeslop.cli.util

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class GlobTest {
    @ParameterizedTest(name = "{0} matches {1}: {2}")
    @CsvSource(
        "*.kt, A.kt, true",
        "*.kt, src/a/A.kt, true",
        "*.kt, A.kts, false",
        "a.kt, aXkt, false",
        "src/*.kt, src/A.kt, true",
        "src/*.kt, src/a/A.kt, false",
        "src/**/A.kt, src/A.kt, true",
        "src/**/A.kt, src/a/b/A.kt, true",
        "src/**/A.kt, lib/src/A.kt, false",
        "src/**, src/a/b, true",
        "src/**, lib/a, false",
        "src/a?.kt, src/ab.kt, true",
        "src/a?.kt, src/abc.kt, false",
        "src/a?b, src/a/b, false"
    )
    fun `matches a path relative to the root`(
        pattern: String,
        path: String,
        matches: Boolean
    ) {
        assertThat(Glob(pattern).matches(path)).isEqualTo(matches)
    }

    @Test
    fun `prints its pattern`() {
        assertThat(Glob("src/**/*.kt")).hasToString("src/**/*.kt")
    }
}
