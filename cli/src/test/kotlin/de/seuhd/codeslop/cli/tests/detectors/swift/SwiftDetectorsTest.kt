package de.seuhd.codeslop.cli.tests.detectors.swift

import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.detectors.Detection
import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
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

    @Test
    fun `finds nil checked for nil and a comparison that holds for a value with itself`() {
        val text =
            """
            XCTAssertNil(nil)
            XCTAssertNil(cart.error)
            XCTAssertNotNil(1)
            XCTAssertNotNil(nil)
            XCTAssertNotNil(cart)
            XCTAssertGreaterThanOrEqual(total, total)
            XCTAssertLessThanOrEqual(total, total)
            XCTAssertGreaterThanOrEqual(total, 0)
            XCTAssertGreaterThan(total, total)
            XCTAssertNil(nil ?? cart)
            """.trimIndent()

        assertThat(lines(XctestTrivialAssertion(), text)).containsExactly(1, 3, 6, 7)
    }

    @Test
    fun `finds a skip under a condition that always holds`() {
        val text =
            """
            try XCTSkipIf(1 == 1)
            try XCTSkipIf(1 == 2)
            try XCTSkipIf(total == total)
            try XCTSkipIf(total == other)
            try XCTSkipIf(1 != 2)
            try XCTSkipIf(!false)
            try XCTSkipUnless(1 == 2)
            try XCTSkipUnless(total == total)
            try XCTSkipUnless(!true)
            try XCTSkipIf("a" == "a", "always")
            try XCTSkipIf(total == total == true)
            try XCTSkipIf(!isSimulator)
            """.trimIndent()

        assertThat(lines(XctestSkipWithoutReason(), text)).containsExactly(1, 3, 5, 6, 7, 9, 10)
    }

    @Test
    fun `finds a delayed block that only fulfills an expectation, and reports one that acts as a warning`() {
        val text =
            """
            DispatchQueue.main.asyncAfter(deadline: .now() + 1) { done.fulfill() }
            DispatchQueue.main.asyncAfter(deadline: .now() + 1, execute: { done.fulfill() })
            DispatchQueue.main.asyncAfter(deadline: .now() + 1) { first.fulfill(); second.fulfill() }
            DispatchQueue.main.asyncAfter(deadline: .now() + 1) { lock.unlock() }
            DispatchQueue.main.asyncAfter(deadline: .now() + 1) { done.fulfill(); lock.unlock() }
            DispatchQueue.main.asyncAfter(deadline: .now() + 1) { }
            DispatchQueue.main.asyncAfter(deadline: .now() + 1, execute: work)
            DispatchQueue.main.async { done.fulfill() }
            asyncAfter(deadline: .now() + 1) { done.fulfill() }
            DispatchQueue.main.asyncAfter(deadline: .now() + 1) { done.fulfill(with: 1) }
            while !ready {
                DispatchQueue.main.asyncAfter(deadline: .now() + 1) { done.fulfill() }
            }
            DispatchQueue.main.asyncAfter(deadline: .now() + 1) { self.done.fulfill() }
            """.trimIndent()

        val scan = RepositoryScan(root)
        val path = "Tests/CartTests.swift"

        assertThat(scan.errors("fixed-wait", path, "import XCTest\n$text").map { it - 1 }).containsExactly(1, 2, 3)
        assertThat(scan.candidates("fixed-wait", path, "import XCTest\n$text").map { it - 1 })
            .containsExactly(4, 5, 6, 10, 14)
    }
}
