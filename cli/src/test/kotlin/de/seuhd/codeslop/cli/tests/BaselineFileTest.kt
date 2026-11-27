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
    fun `reads the counts and skips comments, blank lines, and malformed lines`() {
        val text = "# header\n\nI5\ta.kt\t2\nT3\tb.kt\nN5\tc.kt\tmany\nN9\td.kt\t1\textra\nT3\te.kt\t0\n"

        val baseline = Baseline.parse(text)

        assertThat(baseline.counts)
            .containsExactlyInAnyOrderEntriesOf(mapOf(Baseline.Key("I5", "a.kt") to 2, Baseline.Key("T3", "e.kt") to 0))
        assertThat(baseline.allowed(Baseline.Key("I5", "a.kt"))).isEqualTo(2)
        assertThat(baseline.allowed(Baseline.Key("I5", "b.kt"))).isZero()
    }

    @Test
    fun `reads no counts from a missing file`() {
        assertThat(Baseline.read(work.resolve("missing.tsv")).counts).isEmpty()
        assertThat(Baseline.read(work).counts).isEmpty()
    }

    @Test
    fun `writes the counts above zero, sorted by file and rule, below a comment`() {
        val file = work.resolve("nested/dir/baseline.tsv")
        val counts =
            mapOf(
                Baseline.Key("T3", "b.kt") to 1,
                Baseline.Key("I5", "b.kt") to 2,
                Baseline.Key("I5", "a.kt") to 0,
                Baseline.Key("N5", "a.kt") to 3
            )

        Baseline(counts).write(file)

        val lines = Files.readAllLines(file)
        assertThat(lines.first()).startsWith("#")
        assertThat(lines.drop(1)).containsExactly("N5\ta.kt\t3", "I5\tb.kt\t2", "T3\tb.kt\t1")
        assertThat(Baseline.read(file).counts).isEqualTo(counts.filterValues { it > 0 })
    }
}
