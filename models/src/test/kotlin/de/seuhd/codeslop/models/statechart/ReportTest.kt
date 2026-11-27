package de.seuhd.codeslop.models.statechart

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ReportTest {
    private val view =
        object : ChartView {
            override val title = "Counter"
            override val rules = mapOf("Small" to "The count stays small.", "Even" to "The count stays even.")

            override fun state(state: ModelState) = listOf(if (state["count"].int == 0L) "Zero" else "Positive")

            override fun step(
                action: String,
                from: ModelState,
                to: ModelState
            ) = if (action == "Reset") null else "a user presses $action"
        }

    private fun state(count: Long) = ModelState(mapOf("count" to TlaValue.IntValue(count)))

    private val graph =
        StateGraph(
            states = mapOf("a" to state(0), "b" to state(1), "c" to state(2)),
            initial = setOf("a"),
            steps = listOf(Step("a", "b", "Up"), Step("b", "c", "Up"), Step("c", "b", "Down"), Step("c", "a", "Reset"))
        )

    @Test
    fun `report gives the verdict of each rule and the shortest path to each broken rule in the words of the chart`() {
        val small = BrokenRule("Small", setOf(state(2)), listOf(TraceStep(null, state(0)), TraceStep("Up", state(1))))
        val even = BrokenRule("Even", setOf(state(0)), listOf(TraceStep(null, state(2)), TraceStep("Reset", state(0))))
        val deadlock = BrokenRule(BrokenRule.DEADLOCK, setOf(state(1)), emptyList())
        val result = CheckResult(graph, listOf("Small", "Even"), listOf(small, even, deadlock))

        val lines = report("Counter", view, result, buildChart(view, graph, result.broken)).lines()

        assertThat(lines.first()).startsWith("Model Counter: 3 states and 4 steps, 3 runs")
        assertThat(lines).containsSubsequence(
            "  breaks Small: The count stays small.",
            "  breaks Even: The count stays even.",
            "  1. Zero",
            "  2. a user presses Up -> Positive",
            "  1. Positive",
            "  2. Reset -> Zero"
        )
        assertThat(lines).anyMatch { it.startsWith("  breaks NoDeadlock: ") }
    }

    @Test
    fun `report lists the steps that stay in one state and the steps that the view hides`() {
        val result = CheckResult(graph, listOf("Small"), emptyList())

        val lines = report("Counter", view, result, buildChart(view, graph, result.broken)).lines()

        assertThat(lines).contains(
            "  holds  Small: The count stays small.",
            "  Positive: a user presses Down, a user presses Up"
        )
        assertThat(lines.last { it.isNotEmpty() }).endsWith(": Reset")
    }

    @Test
    fun `report of a chart that draws every step ends with the rules`() {
        val steps = listOf(Step("a", "b", "Up"), Step("b", "a", "Down"))
        val upAndDown = StateGraph(mapOf("a" to state(0), "b" to state(1)), setOf("a"), steps)
        val result = CheckResult(upAndDown, listOf("Even"), emptyList())

        val lines = report("UpAndDown", view, result, buildChart(view, upAndDown, result.broken)).lines()

        assertThat(lines.first()).startsWith("Model UpAndDown: 2 states and 2 steps, 2 runs")
        assertThat(lines.last { it.isNotEmpty() }).isEqualTo("  holds  Even: The count stays even.")
    }
}
