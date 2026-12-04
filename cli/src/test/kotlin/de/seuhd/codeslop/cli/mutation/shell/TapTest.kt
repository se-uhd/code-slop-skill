package de.seuhd.codeslop.cli.mutation.shell

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class TapTest {
    @Test
    fun `names a failing test with the file that the comment after it names`() {
        val tap =
            Tap(
                "1..4\nok 1 sends the report\nnot ok 2 waits for the lock\n" +
                    $$"# (in test file tests/mac-agent.bats, line 9)\n#   `[ \"$status\" -eq 0 ]' failed\n" +
                    "not ok 3 stops in time\nok 4 skips the cache # skip no cache\n"
            )

        assertThat(
            tap.tests
        ).containsExactly("sends the report", "waits for the lock", "stops in time", "skips the cache")
        assertThat(tap.failures).containsExactly("tests/mac-agent.bats: waits for the lock", "stops in time")
    }

    @Test
    fun `names the last failing test without a file at the end of the output`() {
        assertThat(Tap("not ok 1 a test").failures).containsExactly("a test")
        assertThat(Tap("bats: command not found\n").tests).isEmpty()
    }
}
