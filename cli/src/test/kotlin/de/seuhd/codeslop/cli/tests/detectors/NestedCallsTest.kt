package de.seuhd.codeslop.cli.tests.detectors

import de.seuhd.codeslop.cli.support.HANG_SECONDS
import de.seuhd.codeslop.cli.support.withCpuTime
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.detectors.go.GoSkipWithoutReason
import de.seuhd.codeslop.cli.tests.detectors.swift.XctestSkipWithoutReason
import de.seuhd.codeslop.cli.tests.detectors.typescript.NodeSleep
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import java.nio.file.Path
import java.time.Duration

class NestedCallsTest {
    @TempDir
    lateinit var root: Path

    @ParameterizedTest(name = "{1}")
    @MethodSource("detectors")
    @Timeout(value = HANG_SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `reads nested calls in time linear in their depth`(
        detector: Detector,
        path: String,
        innermost: String
    ) {
        val text = SLEEP + "check(\n".repeat(DEPTH) + innermost + ")".repeat(DEPTH) + "\n"

        val [found, work] = withCpuTime { Detection(root).lines(detector, path, text) }

        assertThat(found).containsExactly(DEPTH + 1)
        assertThat(work).isLessThan(Duration.ofSeconds(LINEAR_SECONDS))
    }

    companion object {
        private const val DEPTH = 160_000
        private const val LINEAR_SECONDS = 5L
        private const val SLEEP = "import { setTimeout as sleep } from \"timers/promises\"; "

        @JvmStatic
        fun detectors(): List<Arguments> =
            listOf(
                Arguments.of(GoSkipWithoutReason(), "cart_test.go", "t.Skip()"),
                Arguments.of(XctestSkipWithoutReason(), "Tests/CartTests.swift", "XCTSkip()"),
                Arguments.of(NodeSleep(), "src/cart.test.ts", "sleep(100)")
            )
    }
}
