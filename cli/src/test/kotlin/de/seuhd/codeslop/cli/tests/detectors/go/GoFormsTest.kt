package de.seuhd.codeslop.cli.tests.detectors.go

import de.seuhd.codeslop.cli.tests.Detector
import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

/** The less common syntactic forms that the Go detectors find, such as a sleep after a dot import. */
class GoFormsTest {
    @TempDir
    lateinit var root: Path

    private fun lines(
        detector: Detector,
        text: String
    ) = Detection(root).lines(detector, "cart_test.go", text)

    @Test
    fun `finds a timing field whose name ends with timeout, wait, delay, or interval in any case`() {
        val text =
            """
            func TestFields(t *testing.T) {
                c.timeout = time.Millisecond
                c.retryDelay = 0
                c.pollInterval = time.Millisecond
                c.readTimeoutMs = 10
                c.Timeout = 1
                c.waiters = nil
                c.delayed = true
                c.intervals = nil
                c.timeoutSeconds = 2
            }
            """.trimIndent()

        assertThat(lines(GoTimingField(), text)).containsExactly(2, 3, 4, 5, 10)
    }

    @Test
    fun `finds a receive from a timer, a tick, or a select with one case`() {
        val text =
            """
            func TestWaits(t *testing.T) {
                <-time.NewTimer(time.Second).C
                <-time.NewTicker(time.Second).C
                <-time.Tick(time.Second)
                timer := time.NewTimer(time.Second)
                <-time.After(time.Second)
                time.After(time.Second)
                select {
                case <-time.After(time.Second):
                }
                select {
                case <-done:
                case <-time.After(time.Second):
                }
                select {
                case <-time.After(time.Second):
                default:
                }
                <-time.NewTimer(time.Second).Reset
            }
            """.trimIndent()

        assertThat(lines(GoSleep(), text)).containsExactly(2, 3, 4, 6, 9)
    }

    @Test
    fun `finds a sleep after a dot import and through a function value`() {
        val dot =
            """
            package cart

            import . "time"

            func TestDot(t *testing.T) {
                Sleep(Second)
                <-After(Second)
                wait(Second)
            }
            """.trimIndent()
        val value =
            """
            package cart

            import "time"

            func TestValue(t *testing.T) {
                sleep := time.Sleep
                sleep(time.Second)
                var pause = time.Sleep
                pause(time.Second)
                delay := time.Sleep(time.Second)
                delay(time.Second)
                c.sleep = time.Sleep
                c.sleep(time.Second)
                Sleep(time.Second)
            }
            """.trimIndent()

        assertThat(lines(GoSleep(), dot)).containsExactly(6, 7)
        assertThat(lines(GoSleep(), value)).containsExactly(7, 9, 10)
    }

    @Test
    fun `finds a condition that compares a value with itself, also after an init statement or negated`() {
        val text =
            """
            func TestSelf(t *testing.T) {
                if got != got {
                }
                if v := find(); v != v {
                }
                if !reflect.DeepEqual(got, got) {
                }
                if !errors.Is(err, err) {
                }
                if reflect.DeepEqual(got, got) {
                }
                if !reflect.DeepEqual(got, want) {
                }
                if !reflect.DeepEqual(got, got) || other {
                }
                if got != got && other {
                }
                if find() != find() {
                }
                if !check(got, got) {
                }
                if got.a != got.a {
                }
                if !slices.Equal(got, got) {
                }
            }
            """.trimIndent()

        assertThat(lines(GoTrivialComparison(), text)).containsExactly(2, 4, 6, 8, 22, 24)
    }

    @Test
    fun `finds an error check that logs and returns, and a print to the standard streams`() {
        val text =
            """
            func TestLogged(t *testing.T) {
                if err := find(); err != nil {
                    t.Logf("find: %v", err)
                    return
                }
                if found != nil {
                    t.Log("found")
                    return
                }
                if c.findErr != nil {
                    t.Log("find")
                    return
                }
                if err != nil {
                    return
                }
                if err != nil {
                    fmt.Fprintln(os.Stderr, "unexpected", err)
                }
                if err != nil {
                    fmt.Fprintln(os.Stdout, "unexpected", err)
                }
                if err != nil {
                    fmt.Fprintln(w, "unexpected", err)
                }
                if err != nil {
                    t.Log(err)
                    return
                } else {
                    t.Log("fine")
                }
                if err != nil {
                    t.Log(err); return
                }
                if err != nil {
                    t.Log(err)
                    return err
                }
                t.Fatal("x")
            }
            """.trimIndent()

        assertThat(lines(GoLogInsteadOfFailure(), text)).containsExactly(2, 10, 17, 20, 32)
    }

    @Test
    fun `leaves out TestMain, which has no test to fail`() {
        val text =
            """
            func TestMain(m *testing.M) {
                if err := cleanup(); err != nil {
                    fmt.Fprintf(os.Stderr, "cleanup: %v", err)
                }
                fmt.Println("done")
            }
            func TestOther(t *testing.T) {
                fmt.Println("done")
            }
            """.trimIndent()

        assertThat(lines(GoLogInsteadOfFailure(), text)).containsExactly(7)
    }

    @Test
    fun `finds a trivial assertion of an assertion object, a suite, and its Require`() {
        val text =
            """
            import (
                "github.com/stretchr/testify/assert"
                "github.com/stretchr/testify/require"
                "github.com/stretchr/testify/suite"
            )

            type CartSuite struct {
                suite.Suite
                cart Cart
            }
            type Plain struct{ other.Suite }

            func TestCart(t *testing.T) {
                a := assert.New(t)
                a.Equal(total, total)
                r := require.New(t)
                r.True(total == total)
                a.Equal(total, want)
                b.Equal(total, total)
            }

            func (s *CartSuite) TestTotal() {
                s.Equal(total, total)
                s.Require().Equal(total, total)
                s.Assert().Equal(total, total)
                s.Require(x).Equal(total, total)
                s.Equal(total, want)
            }

            func (p *Plain) TestTotal() {
                p.Equal(total, total)
            }

            func helper(s *CartSuite) {
                s.Equal(total, total)
            }
            """.trimIndent()

        assertThat(lines(TestifyTrivialAssertion(), text)).containsExactly(15, 17, 23, 24, 25)
    }

    @Test
    fun `finds an assertion object of a package under an alias and one assigned to a declared variable`() {
        val text =
            """
            import (
                ta "github.com/stretchr/testify/assert"
            )

            func TestCart(t *testing.T) {
                a := ta.New(t)
                a.Equal(total, total)
                var r *ta.Assertions
                r = ta.New(t)
                r.Equal(total, total)
                o := other.New(t)
                o.Equal(total, total)
            }
            """.trimIndent()

        assertThat(lines(TestifyTrivialAssertion(), text)).containsExactly(7, 10)
    }

    @Test
    fun `finds a literal checked for nil and a comparison of a value with itself in other assertions`() {
        val text =
            """
            func TestCart(t *testing.T) {
                assert.Nil(t, nil)
                assert.Nil(t, err)
                assert.NotNil(t, 1)
                assert.NotNil(t, nil)
                assert.ElementsMatch(t, items, items)
                assert.GreaterOrEqual(t, total, total)
                assert.InDelta(t, total, total, 0.1)
                assert.InDelta(t, total, want, 0.1)
                assert.Contains(t, items, items)
            }
            """.trimIndent()

        assertThat(lines(TestifyTrivialAssertion(), text)).containsExactly(2, 4, 6, 7, 8)
    }

    @Test
    fun `finds a sentinel error that an assertion object compares by its text`() {
        val text =
            """
            func TestFind(t *testing.T) {
                r := require.New(t)
                r.EqualError(err, ErrNotFound.Error())
                r.Equal(ErrNotFound.Error(), err.Error())
                r.Equal("not found", err.Error())
            }
            """.trimIndent()

        assertThat(lines(TestifySentinelText(), text)).containsExactly(3, 4)
    }

    @Test
    fun `finds a select with one case after a dot import and inside a case of a switch`() {
        val dot =
            """
            package cart

            import . "time"

            func TestDot(t *testing.T) {
                select {
                case <-After(Second):
                }
            }
            """.trimIndent()
        val switch =
            """
            package cart

            import "time"

            func TestSwitch(t *testing.T) {
                switch n {
                case 1:
                    select {
                    case <-time.After(time.Second):
                    }
                case 2:
                }
            }
            """.trimIndent()

        assertThat(lines(GoSleep(), dot)).containsExactly(7)
        assertThat(lines(GoSleep(), switch)).containsExactly(9)
    }
}
