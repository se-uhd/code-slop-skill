package de.seuhd.codeslop.cli.tests.detectors.swift

import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class SwiftDetectorsTest {
    @TempDir
    lateinit var root: Path

    private fun lines(
        detector: Detector,
        text: String
    ) = Detection(root).lines(detector, "Tests/CartTests.swift", text)

    @Test
    fun `finds a skip without a reason and a condition that always skips`() {
        val text =
            """
            throw XCTSkip()
            throw XCTSkip(" ")
            throw XCTSkip("needs the calendar permission of the test machine")
            throw XCTSkip(reason)
            try XCTSkipIf(true)
            try XCTSkipIf(false)
            try XCTSkipIf(isSimulator, "needs a device")
            try XCTSkipUnless(false)
            try XCTSkipUnless(true)
            try XCTSkipUnless(hasNetwork, "needs the network")
            """.trimIndent()

        assertThat(lines(XctestSkipWithoutReason(), text)).containsExactly(1, 2, 5, 8)
    }

    @Test
    fun `finds a fixed sleep and a run loop that runs until a date`() {
        val text =
            """
            sleep(1)
            usleep(1000)
            Thread.sleep(forTimeInterval: 1)
            try await Task.sleep(nanoseconds: 1_000_000)
            RunLoop.current.run(until: Date(timeIntervalSinceNow: 1))
            RunLoop.current.run(mode: .default, before: deadline)
            clock.sleep(1)
            while !loaded {
                usleep(1000)
            }
            """.trimIndent()

        assertThat(lines(XctestSleep(), text)).containsExactly(1, 2, 3, 4, 5)
    }

    @Test
    fun `finds an assertion of a constant, of a value with itself, or of two literals`() {
        val text =
            """
            XCTAssert(true)
            XCTAssertTrue(cart.isEmpty)
            XCTAssertFalse(total != total)
            XCTAssertFalse(cart.isEmpty)
            XCTAssertEqual(total, total)
            XCTAssertEqual(1, 1)
            XCTAssertEqual(cart.total, 300)
            XCTAssertIdentical(cart, cart)
            XCTAssertIdentical(cart, store.cart)
            XCTAssertNotNil(cart)
            """.trimIndent()

        assertThat(lines(XctestTrivialAssertion(), text)).containsExactly(1, 3, 5, 6, 8)
    }
}
