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
    fun `names each line that is no entry and keeps a line with whitespace at its end`() {
        val baseline =
            Baseline.parse(
                "# header\nI5\ta.kt\t2 \nI5 b.kt 1\nN5\tc.kt\nN5\tc.kt\tone\nN5\tc.kt\t-1\n\t\t1\n" +
                    "N5\tc.kt\t1\t2\n\nT3\td.kt\t0\n"
            )

        assertThat(baseline.counts)
            .containsExactlyInAnyOrderEntriesOf(
                mapOf(Baseline.Key("I5", "a.kt") to 2, Baseline.Key("T3", "d.kt") to 0)
            )
        assertThat(baseline.malformed).containsExactly(3, 4, 5, 6, 7, 8)
        assertThat(baseline.renamed(mapOf("a.kt" to "e.kt")).malformed).isEqualTo(baseline.malformed)
        assertThat(baseline.problems("b.tsv").first()).startsWith("b.tsv:3: ")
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
