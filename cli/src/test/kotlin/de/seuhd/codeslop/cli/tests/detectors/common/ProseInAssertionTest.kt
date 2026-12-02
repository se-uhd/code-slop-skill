package de.seuhd.codeslop.cli.tests.detectors.common

import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.tests.detectors.Detection
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class ProseInAssertionTest {
    @TempDir
    lateinit var root: Path

    @Test
    fun `counts an empty string at the end of an assertion as a text when min-words is 0`() {
        val config =
            Config(
                mapOf("tests" to mapOf("rules" to mapOf("compares-incidental-prose" to mapOf("min-words" to 0L))))
            )
        val text = "fun total() {\n    assertEquals(total, \"\")\n}\n"

        val lines = Detection(root, config).lines(ProseInAssertion(), "src/test/kotlin/CartTest.kt", text)

        assertThat(lines).containsExactly(2)
    }

    @Test
    fun `counts each empty string that a test of Go compares when min-words is 0, as no input of the next one`() {
        val config =
            Config(
                mapOf("tests" to mapOf("rules" to mapOf("compares-incidental-prose" to mapOf("min-words" to 0L))))
            )
        val text =
            """
            package server

            func TestNames(t *testing.T) {
            	if got := name(); got != "" {
            		t.Errorf("%q", got)
            	}
            	if got := title(); got != "" {
            		t.Errorf("%q", got)
            	}
            }
            """.trimIndent()

        val lines = Detection(root, config).lines(ProseInAssertion(), "server/names_test.go", text)

        assertThat(lines).containsExactly(4, 7)
    }

    @Test
    fun `takes the operand of a comparison only up to the bracket that opens before it, so the local value counts`() {
        val text =
            "fun total() {\n    val label = \"the price of the cart in euro\"\n    assertTrue(label == \"x\")\n}\n"

        assertThat(Detection(root).lines(ProseInAssertion(), "src/test/kotlin/CartTest.kt", text)).containsExactly(2)
    }

    @Test
    fun `takes a text that a comparison holds left of an operand in parentheses`() {
        val text = "fun total() {\n    if (\"the price of the cart in euro\" == (label)) fail()\n}\n"

        assertThat(Detection(root).lines(ProseInAssertion(), "src/test/kotlin/CartTest.kt", text)).containsExactly(2)
    }

    @Test
    fun `gives no candidate for a command line or a list of names, as the stubs of seuhd-infra record them`() {
        val text =
            """
            #!/usr/bin/env bats

            @test "records the calls" {
              run deploy
              [[ ${'$'}output == *"curl --max-filesize 200M --output the bundle of the plugin"* ]]
              [[ ${'$'}output == *"stage_giphy then restart_server then notify_users of the team"* ]]
              [[ ${'$'}output == *"the path ${'$'}BATS_TEST_TMPDIR is gone from the list of the run"* ]]
              [[ ${'$'}output == *"the run - and only the run - checks every bundle"* ]]
            }
            """.trimIndent()

        assertThat(Detection(root).lines(ProseInAssertion(), "tests/deploy.bats", text)).containsExactly(7, 8)
    }

    @Test
    fun `gives no candidate for the parts of a text that the test supplies before its check`() {
        val text =
            """
            import { test } from "node:test";
            import assert from "node:assert/strict";

            test("a refusal reaches the tool with its reason without its period", () => {
              const pane = "x".repeat(10) + "\nError: Model nosuch/model-x was not found\n";
              const body = "The file has active content: a script element in line 3.";
              const sent = run(pane, body, "Error: the key sk-abc123 is invalid");
              assert.ok(sent.reason.endsWith("Error: Model nosuch/model-x was not found"));
              assert.match(sent.refusal, /status 422: The file has active content: a script element in line 3$/);
              assert.equal(sent.redacted, "Error: the key [redacted] is invalid");
              assert.equal(sent.other, "the reason without its period reaches the tool");
            });
            """.trimIndent()

        assertThat(Detection(root).lines(ProseInAssertion(), "test/send.test.ts", text)).containsExactly(11)
    }
}
