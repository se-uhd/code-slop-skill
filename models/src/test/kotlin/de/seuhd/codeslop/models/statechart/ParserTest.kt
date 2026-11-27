package de.seuhd.codeslop.models.statechart

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertTimeoutPreemptively
import java.time.Duration

class ParserTest {
    @Test
    fun `parseTlaValue reads nested sequences, records, sets, and functions`() {
        val value = parseTlaValue("""<<[paid |-> TRUE, note |-> "a \"b\""], {1, -2}, (alice :> 3 @@ bob :> 0)>>""")

        assertThat(value).isEqualTo(
            TlaValue.SeqValue(
                listOf(
                    TlaValue.RecordValue(
                        mapOf("paid" to TlaValue.BoolValue(true), "note" to TlaValue.StringValue("a \"b\""))
                    ),
                    TlaValue.SetValue(listOf(TlaValue.IntValue(1), TlaValue.IntValue(-2))),
                    TlaValue.FunctionValue(
                        listOf(
                            TlaValue.NameValue("alice") to TlaValue.IntValue(3),
                            TlaValue.NameValue("bob") to TlaValue.IntValue(0)
                        )
                    )
                )
            )
        )
    }

    @Test
    fun `parseTlaValue keeps text that it cannot read as a name`() {
        assertThat(parseTlaValue("Nat \\ {0}")).isEqualTo(TlaValue.NameValue("Nat \\ {0}"))
    }

    @Test
    fun `parseModelState joins a value that continues on the next line`() {
        val state = parseModelState("/\\ times = <<\"recent\",\n   \"old\">>\n/\\ count = 2")

        assertThat(state["times"].items.map { it.string }).containsExactly("recent", "old")
    }

    @Test
    fun `parseDot reads the states, the initial state, and the steps of a TLC dump`() {
        val dot =
            """
            strict digraph DiskGraph {
            1 [label="/\\ times = <<>>\n/\\ count = 0",style = filled]
            1 -> -2 [label="Increment",color="black",fontcolor="black"];
            -2 [label="/\\ times = <<\"recent\">>\n/\\ count = 1"];
            }
            """.trimIndent()

        val graph = parseDot(dot)

        assertThat(graph.initial).containsExactly("1")
        assertThat(graph.steps).containsExactly(Step("1", "-2", "Increment"))
        assertThat(graph.states.getValue("-2")["times"].items).containsExactly(TlaValue.StringValue("recent"))
    }

    @Test
    fun `TlcConfig writes the configuration with only the kept invariants`() {
        val config = TlcConfig.parse("SPECIFICATION Spec \\* the model\nCONSTANT MaxCount = 2\nINVARIANTS\n  A\n  B\n")

        val expected = "SPECIFICATION Spec CONSTANT MaxCount = 2\nINVARIANTS B\n"
        assertThat(config.withInvariants(listOf("B"))).isEqualTo(expected)
    }

    @Test
    fun `parseViolations takes the shortest path of each broken rule`() {
        val output =
            """
            Error: Invariant AtMostOne is violated.
            Error: The behavior up to this point is:
            State 1: <Initial predicate>
            /\ count = 0

            State 2: <Increment line 19, col 5 to line 21, col 45 of module Broken>
            /\ count = 1

            State 3: <Increment line 19, col 5 to line 21, col 45 of module Broken>
            /\ count = 2

            Error: Invariant AtMostOne is violated.
            Error: The behavior up to this point is:
            State 1: <Initial predicate>
            /\ count = 0

            State 2: <Correct line 30, col 9 to line 32, col 80 of module Broken>
            /\ count = 2

            Model checking completed. No error has been found.
            """.trimIndent()

        val rule = parseViolations(output).single()

        assertThat(rule.shortestPath.map { it.action }).containsExactly(null, "Correct")
    }

    @Test
    fun `parseViolations reads a rule that an initial state breaks`() {
        val output =
            "Error: Invariant Small is violated by the initial state:\n/\\ x = 5\n/\\ y = 1\n\nFinished computing"

        val rule = parseViolations(output).single()

        assertThat(rule.states.map { it["x"].int }).containsExactly(5L)
    }

    @Test
    fun `deadlock finds the shortest path to a state without a step out`() {
        val state = { x: Long -> ModelState(mapOf("x" to TlaValue.IntValue(x))) }
        val graph =
            StateGraph(
                states = mapOf("a" to state(0), "b" to state(1), "c" to state(2), "d" to state(3)),
                initial = setOf("a"),
                steps = listOf(Step("a", "b", "Up"), Step("b", "c", "Up"), Step("a", "c", "Jump"), Step("b", "d", "Up"))
            )

        val path = deadlock(graph)!!.shortestPath

        assertThat(path.map { it.action }).containsExactly(null, "Jump")
    }

    @Test
    fun `deadlock does not count a state with a step to itself`() {
        val state = ModelState(mapOf("x" to TlaValue.IntValue(0)))
        val graph = StateGraph(mapOf("a" to state), setOf("a"), listOf(Step("a", "a", "Stay")))

        assertThat(deadlock(graph)).isNull()
    }

    @Test
    fun `TlcConfig turns the check for deadlocks off with CHECK_DEADLOCK FALSE`() {
        assertThat(TlcConfig.parse("SPECIFICATION Spec\nCHECK_DEADLOCK FALSE\n").checksDeadlock).isFalse()
    }

    @Test
    fun `parseDot keeps one step for an edge that the dump lists twice`() {
        val nodes = "1 [label=\"x = 0\",style = filled]\n2 [label=\"x = 1\"]\n"
        val dot = nodes + "1 -> 2 [label=\"Up\"];\n1 -> 2 [label=\"Up\"];"

        val graph = parseDot(dot)

        assertThat(graph.steps).containsExactly(Step("1", "2", "Up"))
        assertThat(graph.initial).containsExactly("1")
        assertThat(graph.states.getValue("2")["x"].int).isEqualTo(1L)
    }

    @Test
    fun `parseDot fails for a step from or to a state that the dump does not list`() {
        val node = "1 [label=\"x = 0\",style = filled]\n"

        assertThatThrownBy { parseDot(node + "1 -> 2 [label=\"Up\"];") }
            .isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { parseDot(node + "2 -> 1 [label=\"Down\"];") }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `parseViolations reads a path that follows the violation without the line about the behavior`() {
        val output =
            "Error: Invariant Small is violated.\nState 1: <Initial predicate>\n/\\ x = 0\n\n" +
                "State 2: <Up line 3, col 1 to line 3, col 9 of module M>\n/\\ x = 1\n\nThe end"

        val rule = parseViolations(output).single()

        assertThat(rule.name).isEqualTo("Small")
        assertThat(rule.shortestPath.map { it.action to it.state["x"].int }).containsExactly(null to 0L, "Up" to 1L)
        assertThat(rule.states.map { it["x"].int }).containsExactly(1L)
    }

    @Test
    fun `parseViolations keeps the order of the rules and a rule without a path`() {
        val second = "Error: Invariant Second is violated."
        val first = "Error: Invariant First is violated by the initial state:\n/\\ x = 5"

        val rules = parseViolations("$second\n$first")

        val (withoutPath, initial) = rules
        assertThat(rules.map { it.name }).containsExactly("Second", "First")
        assertThat(withoutPath.states).isEmpty()
        assertThat(withoutPath.shortestPath).isEmpty()
        assertThat(initial.shortestPath.map { it.state["x"].int }).containsExactly(5L)
    }

    @Test
    fun `parseViolations reads a violation and a path at the end of the output`() {
        val withoutPath = parseViolations("Error: Invariant Small is violated.").single()
        val withPath = parseViolations("Error: Invariant Small is violated.\nState 1: <Initial predicate>\n/\\ x = 0")

        assertThat(withoutPath.shortestPath).isEmpty()
        assertThat(withPath.single().shortestPath.map { it.state["x"].int }).containsExactly(0L)
    }

    @Test
    fun `parseViolations takes the first of two shortest paths`() {
        val path = { x: Int ->
            "Error: Invariant Small is violated.\nState 1: <Initial predicate>\n/\\ x = 0\n\n" +
                "State 2: <Up line 3, col 1 to line 3, col 9 of module M>\n/\\ x = $x\n\n"
        }

        val rule = parseViolations(path(1) + path(2)).single()

        assertThat(
            rule.shortestPath
                .last()
                .state["x"]
                .int
        ).isEqualTo(1L)
    }

    @Test
    fun `parseViolations collects each state that breaks a rule across its paths`() {
        val path = { x: Int -> "Error: Invariant Small is violated.\nState 1: <Initial predicate>\n/\\ x = $x\n\n" }

        val rule = parseViolations(path(3) + path(4) + path(3)).single()

        assertThat(rule.states.map { it["x"].int }).containsExactlyInAnyOrder(3L, 4L)
    }

    @Test
    fun `deadlock follows the steps in breadth-first order from each initial state`() {
        val state = { x: Long -> ModelState(mapOf("x" to TlaValue.IntValue(x))) }
        val graph =
            StateGraph(
                states = mapOf("a" to state(0), "b" to state(1), "c" to state(2), "d" to state(3), "e" to state(4)),
                initial = setOf("a", "e"),
                steps =
                    listOf(
                        Step("a", "a", "Stay"),
                        Step("a", "b", "Up"),
                        Step("b", "a", "Down"),
                        Step("e", "d", "Fall"),
                        Step("b", "c", "Up"),
                        Step("c", "b", "Down"),
                        Step("b", "d", "Jump")
                    )
            )

        val rule = deadlock(graph)!!

        assertThat(rule.name).isEqualTo("NoDeadlock")
        assertThat(rule.states).containsExactly(state(3))
        assertThat(rule.shortestPath.map { it.action to it.state })
            .containsExactly(null to state(4), "Fall" to state(3))
    }

    @Test
    fun `deadlock reports a stuck state that no initial state reaches without a path`() {
        val state = { x: Long -> ModelState(mapOf("x" to TlaValue.IntValue(x))) }
        val graph = StateGraph(mapOf("a" to state(0), "b" to state(1)), setOf("a"), listOf(Step("a", "a", "Stay")))

        val rule = deadlock(graph)!!

        assertThat(rule.states).containsExactly(state(1))
        assertThat(rule.shortestPath).isEmpty()
    }

    @Test
    fun `TlcConfig leaves out block comments, also nested ones, and line comments`() {
        val text = "(* CHECK_DEADLOCK FALSE (* old *) *)\nINIT Init\nNEXT Next\nINVARIANTS TypeOK (* Small *) \\* Big\n"

        val config = TlcConfig.parse(text)

        assertThat(config.checksDeadlock).isTrue()
        assertThat(config.invariants).containsExactly("TypeOK")
        assertThat(config.withInvariants(emptyList())).isEqualTo("INIT Init NEXT Next\n")
    }

    @Test
    fun `TlcConfig keeps comment marks inside a string`() {
        val config = TlcConfig.parse("CONSTANT Name = \"(* a *)\"\nINIT Init\n")

        assertThat(config.withInvariants(emptyList())).isEqualTo("CONSTANT Name = \"(* a *)\" INIT Init\n")
    }

    @Test
    fun `deadlock finds the end of a long chain of states in linear time`() {
        val length = 200_000
        val states = (0 until length).associate { "$it" to ModelState(mapOf("x" to TlaValue.IntValue(it.toLong()))) }
        val steps = (1 until length).map { Step("${it - 1}", "$it", "Up") }
        val graph = StateGraph(states, setOf("0"), steps)

        val rule = assertTimeoutPreemptively(Duration.ofSeconds(DEADLOCK_SECONDS)) { deadlock(graph) }

        assertThat(rule?.shortestPath).hasSize(length)
    }

    private companion object {
        const val DEADLOCK_SECONDS = 10L
    }
}
