package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** An entry of `[writing] exclude` needs a path and a reason of at least two words. */
class WritingExclusionTest {
    @Test
    fun `takes an entry with a path and a reason of two words, and names each other entry as a problem`() {
        val table =
            Config(
                Toml.parse(
                    "[writing]\nexclude = [\n" +
                        "  { path = 'copy/**', reason = '  a   copy ' },\n" +
                        "  { path = ' ', reason = 'a copy' },\n" +
                        "  { path = 'one/**', reason = 'copy' },\n" +
                        "  'plain/**',\n]\n"
                )
            ).table("writing")

        assertThat(WritingExclusion.of(table)).containsExactly(WritingExclusion("copy/**", "a   copy"))
        assertThat(WritingExclusion.problems(table)).hasSize(3)
    }
}
