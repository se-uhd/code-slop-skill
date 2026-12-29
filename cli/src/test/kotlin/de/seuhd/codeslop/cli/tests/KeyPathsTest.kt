package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.support.HANG_SECONDS
import de.seuhd.codeslop.cli.support.withCpuTime
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import java.time.Duration
import java.util.concurrent.TimeUnit

/** `KeyPaths` gives each number in a build file the path of the keys and elements around it. */
class KeyPathsTest {
    @Test
    fun `follows the indentation of YAML, also back to a sibling and to the top`() {
        val text = "coverage:\n  status:\n    target: 80\n  range: 70\nlimit: 5\n\nother: 1\n"

        assertThat(KeyPaths.numbers(text))
            .containsExactly("coverage.status.target" to 80.0, "coverage.range" to 70.0, "limit" to 5.0, "other" to 1.0)
    }

    @Test
    fun `follows the elements of XML, without an empty element and without a number outside an element`() {
        val text =
            "<rules version=\"2\">\n  <skip/>\n  <rule><minimum>0.9</minimum></rule>\n  <rule>\n" +
                "    <maximum>3</maximum>\n  </rule>\n</rules>\n7\n"

        assertThat(KeyPaths.numbers(text)).containsExactly("rules.rule.minimum" to 0.9, "rules.rule.maximum" to 3.0)
    }

    @Test
    fun `follows an XML element with a dot or a hyphen in its name`() {
        val text = "<properties>\n  <jacoco.coverage>0.8</jacoco.coverage>\n  <a-b>1</a-b>\n</properties>\n"

        assertThat(KeyPaths.numbers(text)).containsExactly("properties.jacoco.coverage" to 0.8, "properties.a-b" to 1.0)
    }

    @Test
    fun `takes a number without a key only as the text of an XML element`() {
        val text = "{\n  \"ports\": [8080, 8081]\n}\nlimits:\n  - 5\n<rule>4</rule>\n"

        assertThat(KeyPaths.numbers(text)).containsExactly("rule" to 4.0)
    }

    @Test
    fun `takes no name in angle brackets that nothing closes, such as a type argument, for an element`() {
        val text = "tasks.named<Report>(\"report\") {\n  minimum = 1\n}\n// -PtestForks=<n>\nlimit { minimum = 2 }\n"

        assertThat(KeyPaths.numbers(text)).containsExactly("minimum" to 1.0, "limit.minimum" to 2.0)
    }

    @Test
    fun `follows the braces of JSON and of a build script, with and without a key before them`() {
        val text =
            "{\n  \"nyc\": { \"lines\": 90 },\n  \"next\": 2\n}\nkover {\n  verify { minBound = 80 }\n}\n" +
                "x = { a: 1 } ; y: 4\n"

        assertThat(KeyPaths.numbers(text))
            .containsExactly(
                "nyc.lines" to 90.0,
                "next" to 2.0,
                "kover.verify.minBound" to 80.0,
                "x.a" to 1.0,
                "y" to 4.0
            )
    }

    @Test
    @Timeout(value = HANG_SECONDS, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `reads a key after a line of 2,000,000 word characters in linear time`() {
        val text = "a".repeat(LONG) + " limit: 5\n"

        val [numbers, work] = withCpuTime { KeyPaths.numbers(text) }

        assertThat(numbers).containsExactly("limit" to 5.0)
        assertThat(work).isLessThan(Duration.ofSeconds(LINEAR_SECONDS))
    }

    private companion object {
        const val LINEAR_SECONDS = 10L
        const val LONG = 2_000_000
    }
}
