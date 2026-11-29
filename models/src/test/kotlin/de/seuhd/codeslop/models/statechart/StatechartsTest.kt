package de.seuhd.codeslop.models.statechart

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Path
import kotlin.io.path.copyTo
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText

/** Runs TLC from mise.toml, or from the environment variable TLA2TOOLS, on a counter that stops at 2. */
class StatechartsTest {
    private val spec =
        """
        ---- MODULE Counter ----
        EXTENDS Naturals
        VARIABLE count
        Init == count = 0
        Up == count < 2 /\ count' = count + 1
        Next == Up
        Small == count < 2
        ====
        """.trimIndent()

    private val view =
        object : ChartView {
            override val title = "Counter"
            override val rules = mapOf("Small" to "The count stays below 2.")

            override fun state(state: ModelState) = listOf("count ${state["count"].int}")

            override fun step(
                action: String,
                from: ModelState,
                to: ModelState
            ) = "a user presses $action"
        }

    private fun models(dir: Path): Path {
        val models = dir.resolve("tla").createDirectories()
        models.resolve("Counter.tla").writeText(spec)
        models.resolve("Counter.cfg").writeText("INIT Init\nNEXT Next\nINVARIANT Small\n")
        return models
    }

    private fun run(
        dir: Path,
        mode: String,
        vararg options: String
    ): List<String> {
        val paths = listOf("tla", "charts", "work").map { dir.resolve(it).toString() }
        return statecharts(arrayOf(mode, *paths.toTypedArray(), *options), mapOf("Counter" to view)) {
            Tlc(javaCommand(), tla2tools())
        }
    }

    @Test
    fun `write draws the chart of each model and reports the shortest path to each broken rule`(
        @TempDir dir: Path
    ) {
        models(dir)
        val printed = ByteArrayOutputStream()
        val out = System.out
        System.setOut(PrintStream(printed, true, Charsets.UTF_8))

        val problems =
            try {
                run(dir, "write")
            } finally {
                System.setOut(out)
            }

        val chart = dir.resolve("charts/Counter.puml").readText()
        val report = dir.resolve("work/Counter/report.txt").readText()
        assertThat(problems).isEmpty()
        assertThat(printed.toString(Charsets.UTF_8)).startsWith(report)
        assertThat(chart).contains(
            "title Counter",
            "s0 --> s1 : \u2193 a user presses Up",
            "| count 2 | NoDeadlock\\nThe count stays below 2. |"
        )
        assertThat(dir.resolve("charts/Counter.svg").readText()).startsWith("<svg")
        assertThat(report.lines().first()).contains("Counter", "3 states", "2 steps", "2 runs")
        assertThat(report).contains(
            "  breaks Small: The count stays below 2.",
            "  breaks NoDeadlock: $NO_SENTENCE",
            "  3. a user presses Up -> count 2"
        )
    }

    @Test
    fun `check reports each broken rule and each chart that differs from its model`(
        @TempDir dir: Path
    ) {
        models(dir)
        run(dir, "write")
        val chart = dir.resolve("charts/Counter.puml")
        chart.writeText(chart.readText().replace("Counter", "Old counter"))
        val report = dir.resolve("work/Counter/report.txt")

        val problems = run(dir, "check", "--write-task=:doc:charts")

        assertThat(problems).hasSize(3)
        assertThat(problems[0]).startsWith("$chart ").contains("Counter", ":doc:charts")
        assertThat(problems[1]).contains("Counter", "Small", "$report")
        assertThat(problems[2]).contains("Counter", "NoDeadlock", "$report")
    }

    @Test
    fun `check names the command of the option write-command, and without an option no build tool`(
        @TempDir dir: Path
    ) {
        models(dir)
        run(dir, "write")
        val chart = dir.resolve("charts/Counter.puml")
        chart.writeText(chart.readText().replace("Counter", "Old counter"))

        val command = run(dir, "check", "--write-command=mvn -q exec:java@charts").first()
        val plain = run(dir, "check").first()

        assertThat(command).startsWith("$chart ").contains("`mvn -q exec:java@charts`")
        assertThat(plain).startsWith("$chart ").contains("write").doesNotContain("gradle", ":models:")
    }

    @Test
    fun `check reports a sentence of the view for a rule that the configuration does not check`(
        @TempDir dir: Path
    ) {
        models(dir).resolve("Counter.cfg").writeText("INIT Init\nNEXT Next\nCHECK_DEADLOCK FALSE\n")
        run(dir, "write")

        val problems = run(dir, "check")

        assertThat(problems).singleElement().asString().contains("Small", "Counter.cfg")
    }

    @Test
    fun `check reports a chart whose model has no view`(
        @TempDir dir: Path
    ) {
        models(dir).resolve("Counter.cfg").writeText("INIT Init\nNEXT Next\nINVARIANT Small\nCHECK_DEADLOCK FALSE\n")
        run(dir, "write")
        val charts = dir.resolve("charts")
        val removed = charts.resolve("Removed.puml")
        charts.resolve("Counter.puml").copyTo(removed)

        val problems = run(dir, "check")

        assertThat(problems.filter { "$removed" in it }).hasSize(1)
        assertThat(problems.filter { "${charts.resolve("Counter")}" in it }).isEmpty()
    }

    @Test
    fun `check fails and names the log of TLC when TLC stops without checking the model`(
        @TempDir dir: Path
    ) {
        models(dir).resolve("Counter.tla").writeText(spec.replace("Up == count < 2", "Up == count <"))

        assertThatThrownBy { run(dir, "check") }
            .isInstanceOf(IllegalStateException::class.java)
            .hasMessageContaining(dir.resolve("work/Counter/graph/tlc.out").toString())
    }

    @Test
    fun `a model without rules needs one run of TLC, and CHECK_DEADLOCK FALSE turns off the check for deadlocks`(
        @TempDir dir: Path
    ) {
        models(dir).resolve("Counter.cfg").writeText("INIT Init\nNEXT Next\nCHECK_DEADLOCK FALSE\n")

        run(dir, "write")

        val report = dir.resolve("work/Counter/report.txt").readText()
        assertThat(report).startsWith("Model Counter: 3 states and 2 steps, 1 runs").doesNotContain("NoDeadlock")
    }

    @Test
    fun `runStatecharts writes the chart of each model and returns when the mode write reports no problem`(
        @TempDir dir: Path
    ) {
        models(dir)
        val paths = listOf("tla", "charts", "work").map { dir.resolve(it).toString() }

        runStatecharts(arrayOf("write", *paths.toTypedArray()), mapOf("Counter" to view))

        assertThat(dir.resolve("charts/Counter.puml")).exists()
    }
}
