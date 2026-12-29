package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.Repository
import de.seuhd.codeslop.cli.tests.Baseline
import de.seuhd.codeslop.cli.tests.BaselineCommands
import de.seuhd.codeslop.cli.tests.ScanTestsCommand
import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

/** The count of the calls of a node:test mock that an assertion compares, as `overcoupled-test` reads it in Vitest. */
class NodeTestCallCountsTest {
    @TempDir
    lateinit var work: Path

    private val repository by lazy { Repository(work.resolve("repo")) }
    private val out = ByteArrayOutputStream()
    private val err = ByteArrayOutputStream()

    private fun scan(
        heuristics: String? = null,
        warnings: Boolean = false
    ): Int {
        out.reset()
        err.reset()
        val config = Config(mapOf("tests" to listOfNotNull(heuristics?.let { "heuristics" to it }).toMap()))
        return ScanTestsCommand(repository.root, config, PrintStream(out), PrintStream(err)).scan(emptyList(), warnings)
    }

    private fun rows(stream: ByteArrayOutputStream) = OutputRows.placesAndKinds(stream.toString())

    private fun lines(assertions: String) =
        Detection(work).lines(NodeTestCallCounts(), "a.test.ts", "$HEADER${assertions.trimIndent()}")

    @Test
    fun `finds a count of two or more calls in each comparison of node assert`() {
        val text =
            """
            assert.equal(save.mock.callCount(), 2)
            assert.strictEqual(save.mock.callCount(), 3, 'three saves')
            assert.deepEqual(save.mock.calls.length, 2)
            assert.deepStrictEqual(2, save.mock.callCount())
            assert.equal(save.mock.callCount(), orders.length)
            assert.strict.equal(host.save.mock.callCount(), 2)
            assert.ok(save.mock.callCount() === 2)
            assert(save.mock.callCount() >= 2)
            assert.ok(3 > save.mock.calls.length, 'at most two saves')
            assert.ok(save.mock.callCount() == 2)
            assert.ok(save.mock.callCount() <= 3)
            assert.ok(save.mock.callCount() < 4)
            """

        assertThat(lines(text)).containsExactly(3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14)
    }

    @Test
    fun `passes a count of no call or of one call, and a count that no assertion compares`() {
        val text =
            """
            assert.equal(save.mock.callCount(), 0)
            assert.strictEqual(save.mock.callCount(), 1)
            assert.equal(save.mock.calls.length, 1)
            assert.ok(save.mock.callCount() > 0)
            assert.ok(save.mock.callCount() >= 1)
            assert.ok(save.mock.callCount())
            assert.equal(save.mock.calls[0].arguments.length, 2)
            assert.equal(orders.length, 2)
            assert.ok(order.total() === 2)
            while (save.mock.callCount() < 2) await tick()
            const saves = save.mock.callCount()
            """

        assertThat(lines(text)).isEmpty()
    }

    @Test
    fun `fails the scan, and passes with a suppression comment, the baseline, or reported heuristics`() {
        repository.write(PATH, "$HEADER$TWO_SAVES")

        val plain = scan()
        val plainRows = rows(err)
        val reported = scan(heuristics = "report")
        val reportedRows = rows(out)
        val written =
            BaselineCommands(repository.root, Config.EMPTY, PrintStream(out), PrintStream(err)).updateBaseline()
        val tolerated = scan()
        val toleratedRows = rows(out)
        Files.delete(repository.root.resolve(Baseline.DEFAULT_PATH))
        repository.write(PATH, "$HEADER// code-slop: allow overcoupled-test the bank bills each call\n$TWO_SAVES")

        assertThat(plain).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(plainRows).containsExactly("$PATH:3" to RULE)
        assertThat(reported).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(reportedRows).containsExactly("$PATH:3" to RULE, null to "reported-issue-count")
        assertThat(listOf(written, tolerated)).containsOnly(CheckResult.EXIT_CLEAN)
        assertThat(toleratedRows).containsExactly(Baseline.DEFAULT_PATH to "tolerated-error-count")
        assertThat(scan(warnings = true)).isEqualTo(CheckResult.EXIT_CLEAN)
        assertThat(rows(out) + rows(err)).isEmpty()
    }

    private companion object {
        const val RULE = "overcoupled-test"
        const val PATH = "test/order.test.ts"
        const val HEADER = "import { mock, test } from 'node:test'\nimport assert from 'node:assert/strict'\n"
        const val TWO_SAVES = "assert.equal(save.mock.callCount(), 2)\n"
    }
}
