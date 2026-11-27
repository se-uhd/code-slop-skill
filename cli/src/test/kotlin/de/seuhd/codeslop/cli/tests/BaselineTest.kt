package de.seuhd.codeslop.cli.tests

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class BaselineTest {
    @Test
    fun `moves the counts of renamed files to their new paths and adds them up`() {
        val baseline =
            Baseline.parse("# header\nI5\told.kt\t2\nN5\told.kt\t1\nI5\tnew.kt\t1\nI5\tother.kt\t3\n")

        val renamed = baseline.renamed(mapOf("old.kt" to "new.kt"))

        assertThat(renamed.counts).containsExactlyInAnyOrderEntriesOf(
            mapOf(
                Baseline.Key("I5", "new.kt") to 3,
                Baseline.Key("N5", "new.kt") to 1,
                Baseline.Key("I5", "other.kt") to 3
            )
        )
    }

    @Test
    fun `keeps a baseline without renames`() {
        val baseline = Baseline.parse("I5\ta.kt\t2\n")

        assertThat(baseline.renamed(emptyMap()).counts).isEqualTo(baseline.counts)
    }
}
