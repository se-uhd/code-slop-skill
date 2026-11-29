package de.seuhd.codeslop.cli.tests.detectors

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** Forms of the frameworks that the profiles claim and that the detectors missed, each next to a form that passes. */
class MissedFormsTest {
    @TempDir
    lateinit var root: Path

    private val scan by lazy { RepositoryScan(root) }

    @Test
    fun `finds a test that Ignore of kotlin test disables without a reason`() {
        val text =
            """
            import kotlin.test.Ignore
            import kotlin.test.Test

            class LaterTest {
                @Ignore
                @Test
                fun later() {
                }
            }
            """.trimIndent()

        assertThat(scan.errors("skip-without-reason", "src/test/kotlin/LaterTest.kt", text)).containsExactly(5)
    }

    @Test
    fun `finds the bounds of a call count of Mockito and MockK`() {
        val mockito =
            """
            import org.mockito.kotlin.verify

            fun counts() {
                verify(store, atLeast(2)).save(order)
                verify(store, atMost(5)).save(order)
                verify(store, atLeast(1)).save(order)
            }
            """.trimIndent()
        val mockk =
            """
            import io.mockk.verify

            fun counts() {
                verify(atLeast = 2) { store.save(order) }
                verify(atMost = 1) { store.save(order) }
            }
            """.trimIndent()

        assertThat(
            scan.errors("checks-calls-not-outcome", "src/test/kotlin/MockitoTest.kt", mockito)
        ).containsExactly(4, 5)
        assertThat(scan.errors("checks-calls-not-outcome", "src/test/kotlin/MockkTest.kt", mockk)).containsExactly(4)
    }

    @Test
    fun `finds any error of testify through the objects of an assertion and a suite`() {
        val text =
            """
            package shop

            import (
            	"testing"

            	"github.com/stretchr/testify/assert"
            	"github.com/stretchr/testify/suite"
            )

            type ShopSuite struct{ suite.Suite }

            func (s *ShopSuite) TestOrder() {
            	s.Error(err)
            	s.Require().Error(err)
            }

            func TestOrder(tt *testing.T) {
            	a := assert.New(tt)
            	a.Error(err)
            	assert.Error(tt, err)
            	assert.ErrorIs(tt, err, ErrNotFound)
            }
            """.trimIndent()

        assertThat(scan.candidates("broad-expected-failure", "shop_test.go", text)).containsExactly(13, 14, 19, 20)
    }

    @Test
    fun `finds a count of the calls of a mock of Jest that toBe compares`() {
        val text =
            """
            import { expect, jest, test } from '@jest/globals'

            test('saves the order', () => {
              expect(save.mock.calls.length).toBe(3)
              expect(save.mock.calls.length).toBe(1)
              expect(order.items.length).toBe(3)
            })
            """.trimIndent()

        assertThat(scan.errors("checks-calls-not-outcome", "src/order.test.ts", text)).containsExactly(4)
    }
}
