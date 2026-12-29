package de.seuhd.codeslop.cli.tests.detectors.go

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.support.HANG_SECONDS
import de.seuhd.codeslop.cli.support.withCpuTime
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.TimeUnit

class GoDetectorsTest {
    @TempDir
    lateinit var root: Path

    private fun lines(
        detector: Detector,
        text: String,
        config: Config = Config.EMPTY
    ) = Detection(root, config).lines(detector, "cart_test.go", text)

    @Test
    fun `finds an if that only logs and a test that never fails`() {
        val text =
            """
            func TestTotal(t *testing.T) {
                if got := total(); got != 300 {
                    t.Logf("total = %d", got)
                }
            }
            func TestElse(t *testing.T) {
                if ok {
                    t.Log("fine")
                } else {
                    t.Fatal("broken")
                }
            }
            func TestHelper(t *testing.T) {
                t.Log("start")
                check(t)
            }
            func TestEmpty(t *testing.T) {
                if ok {
                }
                t.Error("broken")
            }
            func TestOpen(t *testing.T) {
                if ok {
            """.trimIndent()

        assertThat(lines(GoLogInsteadOfFailure(), text)).containsExactlyInAnyOrder(1, 2)
    }

    @Test
    fun `takes the name of the testing parameter and reads each branch of an if to its end`() {
        val text =
            """
            func TestNamed(tt *testing.T) {
                tt.Log("start")
                tt.Fatal("broken")
            }
            func TestNone() {
                fmt.Println("start")
            }
            func TestCases(t *testing.T) {
                for _, c := range cases {
                    if c.skip {
                        t.Logf("skip %s", c.name)
                        continue
                    }
                    if got := total(c.items); got < 0 {
                        t.Error("negative")
                    } else if got > 9 {
                        t.Log("large")
                    }
                }
            }
            func TestShared(t *testing.T) {
                t.Log("start")
                verify(cart, t)
            }
            """.trimIndent()

        assertThat(lines(GoLogInsteadOfFailure(), text)).containsExactly(5)
    }

    @Test
    fun `finds a skip of the test without a reason or with an empty one`() {
        val text =
            """
            func TestSkips(t *testing.T) {
                t.Skip()
                t.Skip("")
                t.SkipNow()
                t.Skipf("flaky until %s", issue)
                t.Skip(reason)
            }
            """.trimIndent()

        assertThat(lines(GoSkipWithoutReason(), text)).containsExactly(2, 3, 4)
    }

    @Test
    fun `exempts a file with a named build tag, and only by the constraint before the package clause`() {
        val body =
            "\n\npackage cart\n\nfunc TestPoll(t *testing.T) {\n\ttime.Sleep(time.Second)\n" +
                "\tt.Log(\"done\")\n}\n"
        val probe = "//go:build e2e$body"
        val unit = "//go:build !integration$body"
        val late = "package cart\n\n//go:build e2e\n\nfunc TestPoll(t *testing.T) {\n\ttime.Sleep(time.Second)\n}\n"

        val config =
            Config(mapOf("tests" to mapOf("go" to mapOf("exempt-build-tags" to listOf("e2e", "integration")))))

        assertThat(lines(GoSleep(), probe, config)).isEmpty()
        assertThat(lines(GoLogInsteadOfFailure(), probe, config)).isEmpty()
        assertThat(lines(GoSleep(), probe)).containsExactly(6)
        assertThat(lines(GoLogInsteadOfFailure(), probe)).containsExactly(5)
        assertThat(lines(GoSleep(), unit, config)).containsExactly(6)
        assertThat(lines(GoLogInsteadOfFailure(), unit, config)).containsExactly(5)
        assertThat(lines(GoSleep(), late, config)).containsExactly(6)
    }

    @Test
    fun `finds a fixed sleep only outside a polling loop`() {
        val text =
            """
            func TestPoll(t *testing.T) {
                time.Sleep(time.Second)
                for !done() {
                    time.Sleep(time.Millisecond)
                }
            }
            """.trimIndent()

        assertThat(lines(GoSleep(), text)).containsExactly(2)
    }

    @Test
    fun `finds a timing value of the system under test but not a variable of the test`() {
        val text =
            """
            func TestPoll(t *testing.T) {
                p := newPoller()
                p.pollWait = time.Millisecond
                retryTimeout := time.Second
                retryTimeout = 2 * time.Second
                var dialTimeout time.Duration
                dialTimeout = time.Second
                pollWait = time.Second
                cfg.http.Timeout = 0
                if p.pollWait == 0 {
                }
            }
            var (
                replyWait = 90 * time.Second
            )
            const (
                shortWait = time.Millisecond
            )
            idleWait = time.Second
            """.trimIndent()

        assertThat(lines(GoTimingField(), text)).containsExactly(3, 8, 9, 19)
    }

    @Test
    fun `finds a timing value at the start of a file`() {
        assertThat(lines(GoTimingField(), "pollWait = time.Second\n")).containsExactly(1)
    }

    @Test
    fun `finds a trivial testify assertion under an alias of its import, and not one of another package`() {
        val text =
            """
            import (
                tassert "github.com/stretchr/testify/assert"
                "gotest.tools/v3/assert"
            )

            func TestTotal(t *testing.T) {
                tassert.Equal(t, total, total)
                tassert.True(t, ok)
                tassert.True(t, total == total)
                assert.Equal(t, total, total)
            }
            """.trimIndent()

        assertThat(lines(TestifyTrivialAssertion(), text)).containsExactly(7, 9)
    }

    @Test
    fun `finds a sentinel error that testify compares by its text`() {
        val text =
            """
            func TestFind(t *testing.T) {
                require.EqualError(t, err, ErrNotFound.Error())
                require.ErrorContains(t, err, ErrNotFound.Error())
                require.ErrorContains(t, err, "not found")
                assert.Equal(t, ErrNotFound.Error(), err.Error())
                assert.Equal(t, "not found", err.Error())
            }
            """.trimIndent()

        assertThat(lines(TestifySentinelText(), text)).containsExactly(2, 3, 5)
    }

    @Test
    fun `finds a call count of a testify mock, and not a call named Times on another value`() {
        val text =
            """
            func TestRetry(t *testing.T) {
                store.On("Save", order).Return(nil).Times(3)
                store.On("Load", id).Return(order, nil).Times(1)
                policy := retry.Times(3)
            }
            """.trimIndent()

        assertThat(lines(TestifyCallCounts(), text)).containsExactly(2)
    }

    @Test
    fun `finds a sentinel error that EqualValues or Contains of testify compares by its text`() {
        val text =
            """
            func TestFind(t *testing.T) {
                assert.EqualValues(t, ErrNotFound.Error(), err.Error())
                assert.Contains(t, err.Error(), ErrNotFound.Error())
                assert.EqualValues(t, "not found", err.Error())
            }
            """.trimIndent()

        assertThat(lines(TestifySentinelText(), text)).containsExactly(2, 3)
    }

    @Test
    @Timeout(value = HANG_SECONDS, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    fun `finds a fake logger before 2,000,000 characters of receivers that never close in linear time`() {
        val text = "func (f *fake) Log(msg string, _ ...any) {}\n" + "func (".repeat(LONG / "func (".length) + "\n"

        val [found, work] = withCpuTime { lines(GoLossyFakeLogger(), text) }

        assertThat(found).containsExactly(1)
        assertThat(work).isLessThan(Duration.ofSeconds(LINEAR_SECONDS))
    }

    private companion object {
        const val LINEAR_SECONDS = 10L
        const val LONG = 2_000_000
    }
}
