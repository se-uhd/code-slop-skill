package de.seuhd.codeslop.pitestchangedlinesplugin

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.nio.file.Files
import java.nio.file.Path

class LineRangesTest {
    @TempDir
    lateinit var work: Path

    @Test
    fun `contains the lines of each range of a file, also of a file on several lines`() {
        val ranges = LineRanges.parse(listOf("a/b/C.kt 3-5,9", "", "  a/b/C.kt 12  ", "D.kt 1"))

        val inside = listOf(3, 4, 5, 9, 12).map { ranges.contains("a/b/C.kt", it) }
        val outside = listOf(2, 6, 8, 10, 13).map { ranges.contains("a/b/C.kt", it) }

        assertThat(inside).containsOnly(true)
        assertThat(outside).containsOnly(false)
        assertThat(ranges.files).containsExactlyInAnyOrder("a/b/C.kt", "D.kt")
        assertThat(ranges.contains("D.kt", 1)).isTrue()
        assertThat(ranges.contains("a/b/D.kt", 1)).isFalse()
    }

    @Test
    fun `reads the ranges from a file`() {
        val file = Files.writeString(work.resolve("cli.lines"), "a/B.kt 7-8\n")

        val ranges = LineRanges.read(file)

        assertThat(ranges.contains("a/B.kt", 8)).isTrue()
        assertThat(ranges.contains("a/B.kt", 9)).isFalse()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "a/b/C.kt",
            "3-5",
            "a/b/C.kt 3-",
            "a/b/C.kt x",
            "a/b/C.kt 3,,4",
            "a/b/C.kt 3 4",
            "a/b/C.kt 5-3",
            "a/b/C.kt 0-2",
            "a/b/C.kt 99999999999"
        ]
    )
    fun `refuses a line without a file or ranges, and a range that it cannot map to lines`(line: String) {
        assertThatThrownBy { LineRanges.parse(listOf("a/b/D.kt 1", line)) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }
}
