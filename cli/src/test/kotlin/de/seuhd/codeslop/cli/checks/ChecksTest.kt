package de.seuhd.codeslop.cli.checks

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ChecksTest {
    @Test
    fun `the command line offers the checks, and no other name`() {
        assertThat(Checks.all.map { it.name }).containsExactly("check-markdown", "check-comments")
    }
}
