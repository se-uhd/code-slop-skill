package de.seuhd.codeslop.cli.checks

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class ChecksTest {
    @ParameterizedTest
    @ValueSource(strings = ["check-commit", "check-markdown", "check-comments"])
    fun `each subcommand finds the check of its name`(name: String) {
        assertThat(Checks.byName(name)?.name).isEqualTo(name)
    }

    @Test
    fun `the command line offers the three checks and no other name`() {
        assertThat(Checks.all.map { it.name }).containsExactly("check-commit", "check-markdown", "check-comments")
        assertThat(Checks.byName("check-nonsense")).isNull()
    }
}
