package de.seuhd.codeslop.cli.tests.detectors.go

import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class GoTimingFieldTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun `knows a variable of a var block after a call on an earlier line of the block`() {
        val text =
            """
            var (
                client = newClient()
                defaultTimeout = time.Second
            )

            func TestCart(t *testing.T) {
                shop.requestTimeout = time.Millisecond
            }
            """.trimIndent()

        assertThat(Detection(root).lines(GoTimingField(), "cart_test.go", text)).containsExactly(7)
    }

    @Test
    fun `skips a configuration that the test builds and passes on, and keeps the unit that it sets`() {
        val text =
            """
            func TestInjected(t *testing.T) {
                cfg := config{}
                cfg.readTimeout = time.Second
                newServer(cfg)
            }
            func TestPointer(t *testing.T) {
                opts := &server.Options{Port: 1}
                opts.readTimeout = time.Second
                start(t, &opts)
            }
            func TestZero(t *testing.T) {
                var cfg config
                cfg.readTimeout = time.Second
                run(ctx, cfg, true)
            }
            func TestUnit(t *testing.T) {
                c := &Client{}
                c.timeout = time.Second
                _ = c
            }
            func TestBuilt(t *testing.T) {
                p := newPoller()
                p.pollWait = time.Second
                check(p)
            }
            func TestMethod(t *testing.T) {
                cfg := config{}
                cfg.readTimeout = time.Second
                cfg.apply()
                other(cfg.readTimeout)
            }
            func TestAssigned(t *testing.T) {
                var cfg = load()
                cfg.readTimeout = time.Second
                newServer(cfg)
            }
            c.timeout = time.Second
            """.trimIndent()

        assertThat(Detection(root).lines(GoTimingField(), "cart_test.go", text)).containsExactly(18, 23, 28, 34, 37)
    }
}
