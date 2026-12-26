package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.HANG_SECONDS
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.withCpuTime
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.TimeUnit

/**
 * A test file of 50,000 lines scans in less than 5 seconds of CPU time, so that a hook that scans a changed file
 * synchronously finishes before the client times out. Each case repeats one form, because a detector that reads the
 * rest of the file at each repetition takes quadratic time. The error in the last lines shows that the scan reads the
 * whole file. The shell forms have few commands, because the tree of a file with a command on each line does not fit
 * into the memory of the test JVM.
 */
class LongFileTest {
    @TempDir
    lateinit var root: Path

    /**
     * A form of a long test file: its [path], the lines before its body, the lines that repeat, and the lines after its
     * body, with the line and the rule of the [error] in them.
     */
    data class Form(
        val path: String,
        val head: List<String>,
        val body: List<String>,
        val tail: List<String>,
        val error: Pair<Int, String>
    ) {
        override fun toString(): String = path

        fun text(): String {
            val lines = head.toMutableList()
            while (lines.size + body.size + tail.size <= LINES) lines += body
            return (lines + tail).joinToString("\n", postfix = "\n")
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("forms")
    @Timeout(value = HANG_SECONDS, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `finds the error at the end of a test file of 50,000 lines in less than 5 seconds of CPU time`(form: Form) {
        val file = root.resolve(form.path)
        Files.createDirectories(file.parent)
        Files.writeString(file, form.text())
        val scanner = Scanner(root, Config.EMPTY, files = listOf(form.path))

        val [result, work] = withCpuTime { scanner.scan(listOf(form.path), Baseline(emptyMap())) }

        assertThat(result.failures).isEmpty()
        assertThat(result.errors.map { it.line to it.rule }).containsExactly(form.error)
        assertThat(OutputRows.kinds(result.notes.joinToString("\n"))).containsExactly("suppression-comment-example")
        assertThat(work).isLessThan(Duration.ofSeconds(MAX_SECONDS))
    }

    companion object {
        const val LINES = 50_000
        const val MAX_SECONDS = 5L

        private fun bats(
            name: String,
            body: List<String>,
            sleep: Int
        ): Form =
            Form(
                "tests/$name.bats",
                listOf("#!/usr/bin/env bats", "", "@test \"$name\" {"),
                body,
                listOf("  sleep 1", "}"),
                sleep to "fixed-wait"
            )

        @JvmStatic
        fun forms(): List<Form> =
            listOf(
                Form(
                    "e2e/big.spec.ts",
                    listOf(
                        "import { expect, test } from \"@playwright/test\";",
                        "",
                        "test(\"big\", async ({ page }) => {",
                        "  const p = page.locator(\"a\");"
                    ),
                    listOf("  await expect(p).toBeVisible();"),
                    listOf("  expect(1).toBe(1);", "});"),
                    49_999 to "neverfail-test"
                ),
                Form(
                    "internal/app/big_test.go",
                    listOf("package app", "", "import \"testing\"", ""),
                    listOf(
                        "func TestF(t *testing.T) {",
                        "\tgot := F(1)",
                        "\tif got != 1 {",
                        "\t\tt.Fatal(\"x\")",
                        "\t}",
                        "}",
                        ""
                    ),
                    listOf("func TestG(t *testing.T) {", "\tt.Skip()", "}"),
                    49_993 to "neverfail-test"
                ),
                bats("big", listOf("  run true", "", "", "", "", $$"  [ \"$status\" -eq 0 ]", "", "", "", ""), 49_994),
                bats("arrays", listOf("  a=(", "", "", "", "  )"), 49_999),
                bats("parameters", listOf($$"  n=$(echo ${y%%(*})", "", "", "", ""), 49_999),
                Form(
                    "src/test/kotlin/BigTest.kt",
                    listOf(
                        "import org.assertj.core.api.Assertions.assertThat",
                        "import kotlinx.coroutines.runBlocking",
                        ""
                    ),
                    listOf("fun t() = runBlocking {", "    assertThat(f()).isEqualTo(\"v\")", "}", ""),
                    listOf("fun s() {", "    Thread.sleep(1)", "}"),
                    49_997 to "fixed-wait"
                )
            )
    }
}
