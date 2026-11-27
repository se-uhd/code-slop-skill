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

    @Test
    fun `finds a higher count and a new entry, also of a renamed file, and no lower count`() {
        val base = Baseline.parse("I5\told.kt\t2\nN5\ta.kt\t3\nT3\tb.kt\t1\n")
        val current = Baseline.parse("I5\tnew.kt\t3\nN5\ta.kt\t1\nT3\tb.kt\t1\nI2\tb.kt\t1\n")

        val raises = current.raisesOver(base, mapOf("old.kt" to "new.kt"))

        assertThat(raises).containsExactly(
            Baseline.Raise(Baseline.Key("I2", "b.kt"), 1, 0),
            Baseline.Raise(Baseline.Key("I5", "new.kt"), 3, 2)
        )
    }

    @Test
    fun `finds no raise when the counts follow a rename`() {
        val base = Baseline.parse("I5\told.kt\t2\n")

        assertThat(Baseline.parse("I5\tnew.kt\t2\n").raisesOver(base, mapOf("old.kt" to "new.kt"))).isEmpty()
    }
}
