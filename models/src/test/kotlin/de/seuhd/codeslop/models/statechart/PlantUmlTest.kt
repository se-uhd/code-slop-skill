package de.seuhd.codeslop.models.statechart

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class PlantUmlTest {
    private fun state(
        vararg path: String,
        mark: Mark = Mark.NONE,
        rules: Set<String> = emptySet()
    ) = ChartState(path.toList(), mark, rules)

    private fun chart(
        states: List<ChartState>,
        arrows: List<Arrow> = emptyList(),
        panels: List<String> = emptyList()
    ) = Chart("Lamp", states, listOf(states.first().path), arrows, emptyMap(), emptySet(), panels)

    private fun lines(
        chart: Chart,
        rules: Map<String, String> = emptyMap()
    ) = toPlantUml(chart, rules, "Lamp").lines()

    @Test
    fun `a chart without arrows has no note on the arrows in its caption and no legend without a marked state`() {
        val chart = Chart("Lamp", listOf(state("Off")), listOf(listOf("Off")), emptyList(), emptyMap(), emptySet())

        val lines = lines(chart)

        assertThat(lines).contains("title Lamp", "state \"Off\" as s0", "[*] --> s0").doesNotContain("legend right")
        assertThat(lines.single { it.startsWith("caption ") }).endsWith(" Lamp.tla.")
    }

    @Test
    fun `the caption of a chart with arrows explains the arrow before each label`() {
        val chart =
            chart(listOf(state("Off"), state("On")), listOf(Arrow(listOf("Off"), listOf("On"), listOf("press"))))

        assertThat(lines(chart).single { it.startsWith("caption ") }).contains("Lamp.tla.\\n\u2193 and \u2191 ")
    }

    @Test
    fun `an arrow from a state to itself points down`() {
        val chart = chart(listOf(state("Off")), listOf(Arrow(listOf("Off"), listOf("Off"), listOf("wait"))))

        assertThat(lines(chart)).contains("s0 --> s0 : \u2193 wait")
    }

    @Test
    fun `toPlantUml replaces the quotes, bars, and line breaks that PlantUML would misread`() {
        val states = listOf(state("say \"hi\"", mark = Mark.BREAKS, rules = setOf("Polite")), state("a|b\nc"))
        val arrows = listOf(Arrow(states[0].path, states[1].path, listOf("x \"y\" | z")))

        val lines = lines(chart(states, arrows), mapOf("Polite" to "Say \"please\"\n| thanks"))

        assertThat(lines.single { it.startsWith("state \"say") }).startsWith("state \"say 'hi'\" as s0 ")
        assertThat(lines).contains(
            "state \"a/b c\" as s1",
            "s0 --> s1 : \u2193 x 'y' / z",
            "| say 'hi' | Say 'please' / thanks |"
        )
    }

    @Test
    fun `a state that breaks a rule is red, one that may break it is orange, and the legend lists the rules of each`() {
        val states =
            listOf(
                state("A", mark = Mark.BREAKS, rules = setOf("First", "Second")),
                state("B", mark = Mark.MAY_BREAK, rules = setOf("First")),
                state("C")
            )

        val lines = lines(chart(states), mapOf("First" to "The first rule."))

        assertThat(lines).contains(
            "state \"A\" as s0 #FFECEE;line:E72E3B;line.bold;text:CD2834",
            "state \"B\" as s1 #FFF3E6;line:E8730C;line.bold;text:B85A06",
            "state \"C\" as s2",
            "| A | The first rule.\\nSecond |"
        )
        assertThat(lines.single { it.startsWith("| B |") }).contains("some").endsWith(" The first rule. |")
        assertThat(lines.filter { it.startsWith("| ") }).hasSize(2)
    }

    @Test
    fun `toPlantUml numbers the parent states in the order of the chart and nests their states`() {
        val states = listOf(state("P", "x"), state("P", "y"), state("Q", "R", "z"), state("w"))

        val source = toPlantUml(chart(states), emptyMap(), "Lamp")

        assertThat(source).contains(
            """
            state "P" as p0 {
              state "x" as s0
              state "y" as s1
            }
            state "Q" as p1 {
              state "R" as p2 {
                state "z" as s2
              }
            }
            state "w" as s3
            """.trimIndent()
        )
    }

    @Test
    fun `toPlantUml fails when a label names both a state and a parent state`() {
        val chart = chart(listOf(state("Busy"), state("Busy", "printing")))

        assertThatThrownBy { toPlantUml(chart, emptyMap(), "Lamp") }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("[Busy]")
    }

    @Test
    fun `each panel keeps the states of the arrows of the other panels in order with hidden arrows that point down`() {
        val states = listOf(state("Start"), state("Mid"), state("Group", "End"))
        val arrows =
            listOf(
                Arrow(states[0].path, states[1].path, listOf("user"), "User"),
                Arrow(states[0].path, states[2].path, listOf("admin"), "Admin"),
                Arrow(states[2].path, states[0].path, listOf("undo"), "Admin")
            )

        val lines = lines(chart(states, arrows, listOf("User", "Admin")))

        assertThat(lines).contains(
            "  state \"Group\" as q0p0 {",
            "  state \"Group\" as q1p0 {",
            "  q1s2 -up-> q1s0 : \u2191 undo"
        )
        assertThat(lines.filter { "-[hidden]->" in it }).containsExactly(
            "  q0s0 -[hidden]-> q0s2",
            "  q1s0 -[hidden]-> q1s1"
        )
    }
}
