package de.seuhd.codeslop.models.statechart

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText

/** Tests [Tlc] with a script in place of `java` that writes a fixed state graph and prints a given output per rule. */
class TlcTest {
    @TempDir
    lateinit var dir: Path

    private fun check(output: String): CheckResult {
        val models = dir.resolve("tla").createDirectories()
        models.resolve("Counter.tla").writeText("---- MODULE Counter ----\n====\n")
        models.resolve("Counter.cfg").writeText("INIT Init\nNEXT Next\nINVARIANT Small\n")
        dir.resolve("rule.out").writeText(output)
        val java = dir.resolve("java")
        java.writeText(
            """
            #!/bin/sh
            case " $* " in
              *" -dump "*)
                printf '%s\n' '1 [label="count = 0",style = filled]' '1 -> 1 [label="Stay"];' > graph.dot
                echo 'Model checking completed. No error has been found.' ;;
              *) cat '${dir.resolve("rule.out")}' ;;
            esac
            """.trimIndent()
        )
        java.toFile().setExecutable(true)
        return Tlc(java.toString(), dir.resolve("tla2tools.jar")).check(
            models.resolve("Counter.tla"),
            models.resolve("Counter.cfg"),
            dir.resolve("work")
        )
    }

    @Test
    fun `check reads the state graph and the rules that the run of each rule reports`() {
        val result =
            check("Error: Invariant Small is violated by the initial state:\ncount = 0\n\nModel checking completed.")

        assertThat(result.graph.steps).containsExactly(Step("1", "1", "Stay"))
        assertThat(result.rules).containsExactly("Small")
        assertThat(result.broken.map { it.name }).containsExactly("Small")
    }

    @Test
    fun `check fails and names the directory of the run when TLC reports a rule other than the one it checks`() {
        assertThatThrownBy { check("Error: Invariant Other is violated.\nModel checking completed.") }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining(dir.resolve("work/rule-Small").toString())
    }

    @Test
    fun `check fails and names the log of TLC for an error that is not a broken rule`() {
        assertThatThrownBy { check("Error: The value of count is odd.\nModel checking completed.") }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining(dir.resolve("work/rule-Small/tlc.out").toString())
    }
}
