package de.seuhd.codeslop.models.statechart

import de.seuhd.codeslop.models.renderSvg
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class ChartTest {
    private val view =
        object : ChartView {
            override val title = "Counter"
            override val rules = mapOf("Small" to "The count stays small.")

            override fun state(state: ModelState) =
                if (state["count"].int == 0L) listOf("Zero") else listOf("Positive", "count ${state["count"].int}")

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
            steps =
                listOf(
                    Step("a", "b", "Up"),
                    Step("b", "c", "Up"),
                    Step("c", "b", "Down"),
                    Step("c", "a", "Reset")
                )
        )

    @Test
    fun `buildChart hides the steps that the view hides`() {
        val chart = buildChart(view, graph, emptyList())

        assertThat(chart.hidden).containsExactly("Reset")
    }

    @Test
    fun `buildChart marks a state whose model states all break a rule`() {
        val broken = BrokenRule("Small", setOf(state(2)), listOf(TraceStep(null, state(2))))

        val chart = buildChart(view, graph, listOf(broken))

        assertThat(chart.states.single { it.path.last() == "count 2" }.mark).isEqualTo(Mark.BREAKS)
    }

    @Test
    fun `toPlantUml draws an arrow back to an earlier state upwards, with an up arrow before its label`() {
        val source = toPlantUml(buildChart(view, graph, emptyList()), view.rules, "Toy")

        assertThat(source).contains("s2 -up-> s1 : \u2191 a user presses Down")
        assertThat(source).contains("s1 --> s2 : \u2193 a user presses Up")
    }

    @Test
    fun `toPlantUml names the TLA+ model in the caption`() {
        val source = toPlantUml(buildChart(view, graph, emptyList()), view.rules, "Toy")

        assertThat(source.lines().single { it.startsWith("caption ") }).contains("Toy.tla")
    }

    @Test
    fun `toPlantUml writes a title with a line break on one line, so that PlantUML can render the chart`() {
        val titled =
            object : ChartView by view {
                override val title = "Coffee count of a user\r\n(FR-3)"
            }

        val source = toPlantUml(buildChart(titled, graph, emptyList()), view.rules, "Toy")

        assertThat(source.lines()).contains("title Coffee count of a user (FR-3)")
        assertThat(renderSvg(source)).contains(">Coffee count of a user (FR-3)<")
    }

    @Test
    fun `toPlantUml nests the states of a parent in a composite state`() {
        val source = toPlantUml(buildChart(view, graph, emptyList()), view.rules, "Toy")

        val composite = "state \"Positive\" as p0 {\n  state \"count 1\" as s1\n  state \"count 2\" as s2\n}"
        assertThat(source).contains(composite)
    }

    @Test
    fun `toPlantUml draws every state in each panel, with the start and the arrows of the actions of the panel`() {
        val panels = mapOf("Steps up" to setOf("Up"), "Steps down" to setOf("Down"))
        val source = toPlantUml(buildChart(viewWith(panels), graph, emptyList()), view.rules, "Toy")

        assertThat(
            source
        ).contains("state \"Steps up\" as q0 {", "  [*] --> q0s0", "  q0s0 --> q0s1 : \u2193 a user presses Up")
        assertThat(
            source
        ).contains("state \"Steps down\" as q1 {", "  [*] --> q1s0", "  q1s2 -up-> q1s1 : \u2191 a user presses Down")
        assertThat(source).doesNotContain("q0s2 -up-> q0s1", "q1s0 --> q1s1")
    }

    @Test
    fun `buildChart fails when no panel lists the action of an arrow`() {
        assertThatThrownBy { buildChart(viewWith(mapOf("Steps up" to setOf("Up"))), graph, emptyList()) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("Down")
    }

    private fun viewWith(panels: Map<String, Set<String>>): ChartView =
        object : ChartView by view {
            override val panels = panels
        }

    @Test
    fun `buildChart keeps the labels of the steps inside one chart state apart from the arrows`() {
        val chart = buildChart(coarse, graph, emptyList())

        assertThat(chart.inside).containsExactlyEntriesOf(
            mapOf(listOf("Positive") to setOf("a user presses Down", "a user presses Up"))
        )
        assertThat(chart.arrows).containsExactly(Arrow(listOf("Zero"), listOf("Positive"), listOf("a user presses Up")))
    }

    @Test
    fun `buildChart marks a state that some of its model states break, and one that all of them break`() {
        val small = BrokenRule("Small", setOf(state(2)), listOf(TraceStep(null, state(2))))
        val tiny = BrokenRule("Tiny", setOf(state(1)), listOf(TraceStep(null, state(1))))

        val some = buildChart(coarse, graph, listOf(small)).states
        val all = buildChart(coarse, graph, listOf(tiny, small)).states

        assertThat(some.map { Triple(it.path, it.mark, it.rules) }).containsExactly(
            Triple(listOf("Zero"), Mark.NONE, emptySet()),
            Triple(listOf("Positive"), Mark.MAY_BREAK, setOf("Small"))
        )
        assertThat(all.map { it.mark to it.rules.toList() }).containsExactly(
            Mark.NONE to emptyList(),
            Mark.BREAKS to listOf("Small", "Tiny")
        )
    }

    @Test
    fun `buildChart orders the states breadth-first from the start and the arrows by their ends`() {
        val graph =
            StateGraph(
                states = listOf(0L, 1L, 2L, 3L, 5L, 4L).associate { "$it" to state(it) },
                initial = setOf("0"),
                steps =
                    listOf(
                        Step("3", "1", "Down"),
                        Step("0", "2", "Up"),
                        Step("0", "3", "Jump"),
                        Step("2", "1", "Down"),
                        Step("3", "2", "Down"),
                        Step("0", "2", "Skip")
                    )
            )

        val chart = buildChart(view, graph, emptyList())

        assertThat(chart.states.map { it.path.last() })
            .containsExactly("Zero", "count 2", "count 3", "count 1", "count 4", "count 5")
        assertThat(chart.arrows.first().labels).containsExactly("a user presses Skip", "a user presses Up")
        assertThat(chart.arrows).containsExactly(
            Arrow(path(0), path(2), listOf("a user presses Skip", "a user presses Up")),
            Arrow(path(0), path(3), listOf("a user presses Jump")),
            Arrow(path(2), path(1), listOf("a user presses Down")),
            Arrow(path(3), path(2), listOf("a user presses Down")),
            Arrow(path(3), path(1), listOf("a user presses Down"))
        )
    }

    private fun path(count: Long) = view.state(state(count))

    private val coarse =
        object : ChartView by view {
            override fun state(state: ModelState) = listOf(if (state["count"].int == 0L) "Zero" else "Positive")
        }
}
