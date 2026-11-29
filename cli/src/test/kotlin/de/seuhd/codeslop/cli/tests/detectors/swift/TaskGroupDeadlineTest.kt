package de.seuhd.codeslop.cli.tests.detectors.swift

import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** I5 takes a sleep in a child task that races the others of a task group for a deadline, not for a fixed wait. */
class TaskGroupDeadlineTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun `leaves out the deadline of a task group and keeps a sleep without a race`() {
        val text =
            """
            import XCTest

            final class ClientTests: XCTestCase {
                func testAnswers() async throws {
                    try await withThrowingTaskGroup(of: Void.self) { group in
                        group.addTask { try await client.waitForAnswer() }
                        group.addTask {
                            try await Task.sleep(nanoseconds: 5_000_000_000)
                            throw TimeoutError()
                        }
                        try await group.next()
                        group.cancelAll()
                    }
                }

                func testWaits() async throws {
                    await withTaskGroup(of: Void.self) { group in
                        group.addTask { try? await Task.sleep(nanoseconds: 100_000_000) }
                        await group.next()
                        group.cancelAll()
                    }
                    try await Task.sleep(nanoseconds: 100_000_000)
                }
            }
            """.trimIndent()

        assertThat(RepositoryScan(root).errors("I5", "Tests/ClientTests.swift", text)).containsExactly(18, 22)
    }
}
