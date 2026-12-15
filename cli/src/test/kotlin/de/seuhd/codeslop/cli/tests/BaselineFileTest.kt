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
        val text =
            "# header\n\nfixed-sleep\ta.kt\t2\nalways-passing-test\tb.kt\nskip-without-reason\tc.kt\tmany\n" +
                "broad-expected-failure\td.kt\t1\textra\nalways-passing-test\te.kt\t0\n"

        val baseline = Baseline.parse(text)

        assertThat(baseline.counts)
            .containsExactlyInAnyOrderEntriesOf(
                mapOf(
                    Baseline.Key("fixed-sleep", "a.kt") to 2,
                    Baseline.Key("always-passing-test", "e.kt") to 0
                )
            )
        assertThat(baseline.allowed(Baseline.Key("fixed-sleep", "a.kt"))).isEqualTo(2)
        assertThat(baseline.allowed(Baseline.Key("fixed-sleep", "b.kt"))).isZero()
    }

    @Test
    fun `does not read counts from a missing file`() {
        assertThat(Baseline.read(work.resolve("missing.tsv")).counts).isEmpty()
        assertThat(Baseline.read(work).counts).isEmpty()
    }

    @Test
    fun `writes the counts above zero, sorted by file and rule, below a comment`() {
        val file = work.resolve("nested/dir/baseline.tsv")
        val counts =
            mapOf(
                Baseline.Key("always-passing-test", "b.kt") to 1,
                Baseline.Key("fixed-sleep", "b.kt") to 2,
                Baseline.Key("fixed-sleep", "a.kt") to 0,
                Baseline.Key("skip-without-reason", "a.kt") to 3
            )

        Baseline(counts).write(file)

        val lines = Files.readAllLines(file)
        assertThat(lines.first()).startsWith("#")
        assertThat(
            lines.drop(1)
        ).containsExactly("skip-without-reason\ta.kt\t3", "always-passing-test\tb.kt\t1", "fixed-sleep\tb.kt\t2")
        assertThat(Baseline.read(file).counts).isEqualTo(counts.filterValues { it > 0 })
    }
}
