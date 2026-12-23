package de.seuhd.codeslop.cli.tests

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class BaselineTest {
    @Test
    fun `moves the counts of renamed files to their new paths and adds them up`() {
        val baseline =
            Baseline.parse(
                "$HEADER\nfixed-wait,old.kt,2\nneverfail-test,old.kt,1\nfixed-wait,new.kt,1\n" +
                    "fixed-wait,other.kt,3\n"
            )

        val renamed = baseline.renamed(mapOf("old.kt" to "new.kt"))

        assertThat(renamed.counts).containsExactlyInAnyOrderEntriesOf(
            mapOf(
                Baseline.Key("fixed-wait", "new.kt") to 3,
                Baseline.Key("neverfail-test", "new.kt") to 1,
                Baseline.Key("fixed-wait", "other.kt") to 3
            )
        )
    }

    @Test
    fun `names each line that is no entry and keeps a count with whitespace at its end`() {
        val baseline =
            Baseline.parse(
                "$HEADER\nfixed-wait,a.kt,2 \nfixed-wait\tb.kt\t1\nneverfail-test,c.kt\n" +
                    "neverfail-test,c.kt,one\nneverfail-test,c.kt,-1\n,,1\n" +
                    "neverfail-test,c.kt,1,2\n\nneverfail-test,\"d,e.kt\",0\nfixed-wait,\"open,1\n"
            )

        assertThat(baseline.counts)
            .containsExactlyInAnyOrderEntriesOf(
                mapOf(Baseline.Key("fixed-wait", "a.kt") to 2, Baseline.Key("neverfail-test", "d,e.kt") to 0)
            )
        assertThat(baseline.malformed).containsExactly(3, 4, 5, 6, 7, 8, 11)
        assertThat(baseline.renamed(mapOf("a.kt" to "e.kt")).malformed).isEqualTo(baseline.malformed)
        assertThat(baseline.problems("b.csv").first()).startsWith("b.csv:3: ").contains("commas")
    }

    @Test
    fun `names a first line that is not the header and reads the entries after it`() {
        val baseline = Baseline.parse("\nfixed-wait,a.kt,2\nfixed-wait,b.kt,1\nfixed-wait b.kt\n")

        assertThat(baseline.counts).containsExactlyEntriesOf(mapOf(Baseline.Key("fixed-wait", "b.kt") to 1))
        assertThat(baseline.problems("b.csv")).hasSize(2)
        assertThat(baseline.problems("b.csv").first()).startsWith("b.csv:2: ").contains(HEADER)
        assertThat(baseline.renamed(emptyMap()).problems("b.csv")).isEqualTo(baseline.problems("b.csv"))
        assertThat(Baseline.parse("").problems("b.csv")).isEmpty()
    }

    @Test
    fun `keeps a baseline without renames`() {
        val baseline = Baseline.parse("$HEADER\nfixed-wait,a.kt,2\n")

        assertThat(baseline.renamed(emptyMap()).counts).isEqualTo(baseline.counts)
    }

    @Test
    fun `finds a higher count and a new entry, also of a renamed file, and no lower count`() {
        val base =
            Baseline.parse(
                "$HEADER\nfixed-wait,old.kt,2\nneverfail-test,a.kt,3\nneverfail-test,b.kt,1\n"
            )
        val current =
            Baseline.parse(
                "$HEADER\nfixed-wait,new.kt,3\nneverfail-test,a.kt,1\nneverfail-test,b.kt,1\n" +
                    "overcoupled-test,b.kt,1\n"
            )

        val raises = current.raisesOver(base, mapOf("old.kt" to "new.kt"))

        assertThat(raises).containsExactly(
            Baseline.Raise(Baseline.Key("overcoupled-test", "b.kt"), 1, 0),
            Baseline.Raise(Baseline.Key("fixed-wait", "new.kt"), 3, 2)
        )
    }

    @Test
    fun `does not find a raise when the counts follow a rename`() {
        val base = Baseline.parse("$HEADER\nfixed-wait,old.kt,2\n")

        assertThat(
            Baseline.parse("$HEADER\nfixed-wait,new.kt,2\n").raisesOver(base, mapOf("old.kt" to "new.kt"))
        ).isEmpty()
    }

    private companion object {
        const val HEADER = "rule,file,count"
    }
}
