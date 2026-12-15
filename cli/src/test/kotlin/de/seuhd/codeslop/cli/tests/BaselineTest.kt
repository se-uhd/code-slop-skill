package de.seuhd.codeslop.cli.tests

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class BaselineTest {
    @Test
    fun `moves the counts of renamed files to their new paths and adds them up`() {
        val baseline =
            Baseline.parse(
                "# header\nfixed-sleep\told.kt\t2\nskip-without-reason\told.kt\t1\nfixed-sleep\tnew.kt\t1\n" +
                    "fixed-sleep\tother.kt\t3\n"
            )

        val renamed = baseline.renamed(mapOf("old.kt" to "new.kt"))

        assertThat(renamed.counts).containsExactlyInAnyOrderEntriesOf(
            mapOf(
                Baseline.Key("fixed-sleep", "new.kt") to 3,
                Baseline.Key("skip-without-reason", "new.kt") to 1,
                Baseline.Key("fixed-sleep", "other.kt") to 3
            )
        )
    }

    @Test
    fun `names each line that is no entry and keeps a line with whitespace at its end`() {
        val baseline =
            Baseline.parse(
                "# header\nfixed-sleep\ta.kt\t2 \nfixed-sleep b.kt 1\nskip-without-reason\tc.kt\n" +
                    "skip-without-reason\tc.kt\tone\nskip-without-reason\tc.kt\t-1\n\t\t1\n" +
                    "skip-without-reason\tc.kt\t1\t2\n\nalways-passing-test\td.kt\t0\n"
            )

        assertThat(baseline.counts)
            .containsExactlyInAnyOrderEntriesOf(
                mapOf(Baseline.Key("fixed-sleep", "a.kt") to 2, Baseline.Key("always-passing-test", "d.kt") to 0)
            )
        assertThat(baseline.malformed).containsExactly(3, 4, 5, 6, 7, 8)
        assertThat(baseline.renamed(mapOf("a.kt" to "e.kt")).malformed).isEqualTo(baseline.malformed)
        assertThat(baseline.problems("b.tsv").first()).startsWith("b.tsv:3: ")
    }

    @Test
    fun `keeps a baseline without renames`() {
        val baseline = Baseline.parse("fixed-sleep\ta.kt\t2\n")

        assertThat(baseline.renamed(emptyMap()).counts).isEqualTo(baseline.counts)
    }

    @Test
    fun `finds a higher count and a new entry, also of a renamed file, and no lower count`() {
        val base =
            Baseline.parse(
                "fixed-sleep\told.kt\t2\nskip-without-reason\ta.kt\t3\nalways-passing-test\tb.kt\t1\n"
            )
        val current =
            Baseline.parse(
                "fixed-sleep\tnew.kt\t3\nskip-without-reason\ta.kt\t1\nalways-passing-test\tb.kt\t1\n" +
                    "checks-calls-not-outcome\tb.kt\t1\n"
            )

        val raises = current.raisesOver(base, mapOf("old.kt" to "new.kt"))

        assertThat(raises).containsExactly(
            Baseline.Raise(Baseline.Key("checks-calls-not-outcome", "b.kt"), 1, 0),
            Baseline.Raise(Baseline.Key("fixed-sleep", "new.kt"), 3, 2)
        )
    }

    @Test
    fun `does not find a raise when the counts follow a rename`() {
        val base = Baseline.parse("fixed-sleep\told.kt\t2\n")

        assertThat(Baseline.parse("fixed-sleep\tnew.kt\t2\n").raisesOver(base, mapOf("old.kt" to "new.kt"))).isEmpty()
    }
}
