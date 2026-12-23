package de.seuhd.codeslop.cli.tests

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class BaselineFileTest {
    @TempDir
    lateinit var work: Path

    @Test
    fun `reads the counts after the header and skips blank lines and malformed lines`() {
        val text =
            "rule,file,count\n\nfixed-wait,a.kt,2\nneverfail-test,b.kt\nneverfail-test,c.kt,many\n" +
                "neverfail-test,d.kt,1,extra\nneverfail-test,e.kt,0\n"

        val baseline = Baseline.parse(text)

        assertThat(baseline.counts)
            .containsExactlyInAnyOrderEntriesOf(
                mapOf(
                    Baseline.Key("fixed-wait", "a.kt") to 2,
                    Baseline.Key("neverfail-test", "e.kt") to 0
                )
            )
        assertThat(baseline.allowed(Baseline.Key("fixed-wait", "a.kt"))).isEqualTo(2)
        assertThat(baseline.allowed(Baseline.Key("fixed-wait", "b.kt"))).isZero()
    }

    @Test
    fun `does not read counts from a missing file`() {
        assertThat(Baseline.read(work.resolve("missing.csv")).counts).isEmpty()
        assertThat(Baseline.read(work).counts).isEmpty()
    }

    @Test
    fun `writes the counts above zero, sorted by file and rule, below the header`() {
        val file = work.resolve("nested/dir/baseline.csv")
        val counts =
            mapOf(
                Baseline.Key("neverfail-test", "b.kt") to 1,
                Baseline.Key("fixed-wait", "b.kt") to 2,
                Baseline.Key("fixed-wait", "a.kt") to 0,
                Baseline.Key("neverfail-test", "a.kt") to 3,
                Baseline.Key("fixed-wait", "c \"d\",e.kt") to 1
            )

        Baseline(counts).write(file)

        assertThat(Files.readAllLines(file)).containsExactly(
            "rule,file,count",
            "neverfail-test,a.kt,3",
            "fixed-wait,b.kt,2",
            "neverfail-test,b.kt,1",
            "fixed-wait,\"c \"\"d\"\",e.kt\",1"
        )
        assertThat(Baseline.isBaseline(file)).isTrue()
        assertThat(Baseline.read(file).counts).isEqualTo(counts.filterValues { it > 0 })
    }

    @Test
    fun `takes only a file that starts with the header as a baseline`() {
        val tsv = Files.writeString(work.resolve("baseline.tsv"), "# header\nfixed-wait\ta.kt\t1\n")

        assertThat(Baseline.isBaseline(tsv)).isFalse()
        assertThat(Baseline.isBaseline(work.resolve("missing.csv"))).isFalse()
    }
}
