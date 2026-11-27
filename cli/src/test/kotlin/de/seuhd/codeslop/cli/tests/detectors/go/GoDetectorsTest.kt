package de.seuhd.codeslop.cli.tests.detectors.go

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class GoDetectorsTest {
    @TempDir
    lateinit var root: Path

    private fun lines(
        detector: Detector,
        text: String,
        config: Config = Config.EMPTY
    ) = Detection(root, config).lines(detector, "cart_test.go", text)

    private fun tags(
        rule: String,
        vararg tags: String
    ) = Config(mapOf("tests" to mapOf("rules" to mapOf(rule to mapOf("go-build-tags" to tags.toList())))))

    @Test
    fun `finds a test function that go test does not run`() {
        val text =
            """
            func Testtotal(t *testing.T) {
            }
            func TestTotal(t *testing.T) {
            }
            func TestCart(cart Cart) {
            }
            func TestMain(m *testing.M) {
            }
            func Test(t *testing.T) {
            }
            func Test_total(t *testing.T) {
            }
            func TestHelper(tb testing.TB) {
            }
            """.trimIndent()

        assertThat(lines(GoTestSignature(), text)).containsExactly(1, 5, 13)
    }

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
    fun `exempts a file with a build tag of a probe`() {
        val text = "//go:build e2e\n\nfunc TestPoll(t *testing.T) {\n\ttime.Sleep(time.Second)\n\tt.Log(\"done\")\n}\n"
        val slow = text.replace("e2e", "slow")

        assertThat(lines(GoSleep(), text)).isEmpty()
        assertThat(lines(GoLogInsteadOfFailure(), text)).isEmpty()
        assertThat(lines(GoSleep(), slow)).containsExactly(4)
        assertThat(lines(GoSleep(), slow, tags("I5", "slow"))).isEmpty()
        assertThat(lines(GoSleep(), text, tags("I5", "slow"))).containsExactly(4)
        assertThat(lines(GoLogInsteadOfFailure(), slow)).containsExactly(3)
        assertThat(lines(GoLogInsteadOfFailure(), slow, tags("T3c", "slow"))).isEmpty()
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
    fun `finds a timing value of the code under test but not a variable of the test`() {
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
}
