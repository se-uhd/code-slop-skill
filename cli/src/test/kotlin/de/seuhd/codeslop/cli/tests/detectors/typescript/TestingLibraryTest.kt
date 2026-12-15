package de.seuhd.codeslop.cli.tests.detectors.typescript

import de.seuhd.codeslop.cli.tests.detectors.RepositoryScan
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/**
 * `repeats-production-text` reads a query of Testing Library under `.not.toBeInTheDocument()` as a check of absence, as
 * the profiles require. The text of a query stays compared text, and the text of another call is a test input.
 */
class TestingLibraryTest {
    @TempDir
    lateinit var root: Path

    private val production =
        mapOf(
            "src/greet.ts" to
                "export const old = 'welcome to the old system'\nexport const now = 'welcome to the new system'\n"
        )

    @Test
    fun `leaves out the text of a query that the test expects to be absent`() {
        val text =
            """
            import { expect, test } from 'vitest'
            import { render, screen } from '@testing-library/react'

            test('greets with the new text', () => {
              render(greeting())
              expect(screen.queryByText('welcome to the old system')).not.toBeInTheDocument()
              expect(screen.getByText('welcome to the new system')).toBeInTheDocument()
              expect(lookup('welcome to the new system')).not.toBeInTheDocument()
            })
            """.trimIndent()

        assertThat(
            RepositoryScan(root).errors("repeats-production-text", "src/greet.test.ts", text, production)
        ).containsExactly(7)
    }

    @Test
    fun `keeps the text of a query in a file of a framework whose profile does not name searches`() {
        val text =
            """
            import { test } from 'node:test'
            import assert from 'node:assert'

            test('greets with the new text', () => {
              assert.ok(!screen.queryByText('welcome to the old system'))
              assert.equal(screen.queryByText('welcome to the new system'), null)
            })
            """.trimIndent()

        assertThat(
            RepositoryScan(root).errors("repeats-production-text", "src/greet.test.ts", text, production)
        ).containsExactly(5, 6)
    }
}
