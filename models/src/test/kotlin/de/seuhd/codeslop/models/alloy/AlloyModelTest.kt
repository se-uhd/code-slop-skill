package de.seuhd.codeslop.models.alloy

import edu.mit.csail.sdg.alloy4.A4Reporter
import edu.mit.csail.sdg.parser.CompUtil
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.writeText

class AlloyModelTest {
    private val model =
        """
        abstract sig Bool {}
        one sig True, False extends Bool {}
        abstract sig Color {}
        one sig RED, GREEN extends Color {}
        sig Instant {}
        sig Lamp {
            on: one Bool, color: one Color, started: lone Instant,
            history: seq Instant, next: set Lamp, parts: some Instant
        }
        fun lampNameMaxLength: Int { 40 }
        fun lampNamePattern: String { "[a-z]+" }
        fun same[n: Int]: Int { n }
        pred lit[l: Lamp] { l.on = True }
        """.trimIndent()

    @Test
    fun `bounds holds the value of each function without parameters whose body is a constant`() {
        assertThat(AlloyModel.parse(model).bounds)
            .containsExactlyInAnyOrderEntriesOf(mapOf("lampNameMaxLength" to 40, "lampNamePattern" to "[a-z]+"))
    }

    @Test
    fun `an abstract sig with one sigs is an enum unless it is a value sig`() {
        assertThat(AlloyModel.parse(model).enumSigs.map { it.name }).containsExactly("Color")
        assertThat(AlloyModel.parse(model, setOf("Color")).enumSigs.map { it.name }).containsExactly("Bool")
    }

    @Test
    fun `a sig that is neither abstract nor a one sig nor a value sig is a class`() {
        assertThat(AlloyModel.parse(model).classSigs.map { it.name }).containsExactly("Lamp")
        assertThat(AlloyModel.parse(model, setOf("Bool")).classSigs.map { it.name }).containsExactly("Instant", "Lamp")
    }

    @Test
    fun `the multiplicity and the target of a field follow its declaration`() {
        val fields =
            AlloyModel
                .parse(model)
                .classSigs
                .single()
                .fields

        assertThat(fields.map { "${it.label}: ${it.multiplicity} ${it.target}" })
            .containsExactly(
                "on: one Bool",
                "color: one Color",
                "started: lone Instant",
                "history: seq Instant",
                "next: set Lamp",
                "parts: some Instant"
            )
    }

    @Test
    fun `read parses a model from a file, and execute runs its commands`(
        @TempDir dir: Path
    ) {
        val file = dir.resolve("Lamps.als")
        file.writeText("$model\nassert AlwaysOn { all l: Lamp | lit[l] }\ncheck AlwaysOn for 2")

        val solution = AlloyModel.read(file).execute("AlwaysOn")

        assertThat(solution.satisfiable()).isTrue()
    }

    @Test
    fun `a model takes Text, Number, Bool, and Instant as value sigs unless it names others`() {
        val model =
            AlloyModel(
                CompUtil.parseEverything_fromString(
                    A4Reporter.NOP,
                    "sig Number {}\nsig Account { balance: one Number }"
                )
            )

        assertThat(model.valueSigs).containsExactlyInAnyOrder("Text", "Number", "Bool", "Instant")
        assertThat(model.classSigs.map { it.name }).containsExactly("Account")
    }

    @Test
    fun `bounds leaves out a function whose body is neither a number nor a string`() {
        val functions =
            """
            sig Lamp {}
            fun nothing: set Lamp { none }
            fun lamps: set Lamp { Lamp }
            fun total: Int { 1 + 2 }
            fun same: univ -> univ { iden }
            fun limit: Int { 3 }
            """.trimIndent()

        assertThat(AlloyModel.parse(functions).bounds).containsExactlyEntriesOf(mapOf("limit" to 3))
    }

    @Test
    fun `an abstract sig without one sigs that extend it is no enum, and its other subsigs are classes`() {
        val shapes = "abstract sig Shape {}\nsig Circle extends Shape {}\none sig Unit in Shape {}"

        val model = AlloyModel.parse(shapes)

        assertThat(model.enumSigs).isEmpty()
        assertThat(model.children("Shape")).isEmpty()
        assertThat(model.classSigs.map { it.name }).containsExactly("Circle")
    }

    @Test
    fun `a field that is a relation or a transposed field has the multiplicity other`() {
        val fields =
            AlloyModel
                .parse("sig Lamp { links: Lamp -> Lamp, back: ~links }")
                .classSigs
                .single()
                .fields

        assertThat(fields.map { it.multiplicity }).containsExactly("other", "other")
        assertThat(fields.first().target).isEqualTo("Lamp")
    }
}
