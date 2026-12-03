package de.seuhd.codeslop.cli.tests.detectors.common

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** A name of a limit holds a word of a limit as a part, or starts with a prefix of the repository. */
class LimitsTest {
    @Test
    fun `finds a word of a limit as a part of a name, and a prefix of the repository`() {
        val names =
            listOf("MAX_TITLE", "TITLE_LIMIT", "maxTitle", "pageMinimum", "WATCH_FOR_MS", "MAXIMAL", "TITLELIMIT")

        assertThat(names.filter { Limits.limit(it, emptyList()) })
            .containsExactly("MAX_TITLE", "TITLE_LIMIT", "maxTitle", "pageMinimum")
        assertThat(names.filter { Limits.limit(it, listOf("WATCH", "TITLELIMIT")) })
            .containsExactly("MAX_TITLE", "TITLE_LIMIT", "maxTitle", "pageMinimum", "WATCH_FOR_MS", "TITLELIMIT")
    }
}
