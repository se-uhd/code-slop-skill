package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** `TestSpans` finds the test around an offset of a file, from the first character of a test to its last. */
class TestSpansTest {
    private val text = "fun first() {\n    one()\n}\n\nfun second() {\n    two()\n}\n"
    private val spans =
        TestSpans(SourceFile("src/test/kotlin/OrderTest.kt", Languages.of("OrderTest.kt") { text }!!, text))

    @Test
    fun `finds the first test from its first character`() {
        assertThat(spans.of(0)).isEqualTo(0)
        assertThat(spans.of(text.indexOf("one"))).isEqualTo(0)
    }

    @Test
    fun `finds the second test and no test between the two`() {
        assertThat(spans.of(text.indexOf("two"))).isEqualTo(1)
        assertThat(spans.of(text.indexOf("\n\n") + 1)).isNull()
    }
}
