package de.seuhd.codeslop.models.alloy

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.copyTo
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText

class ClassDiagramTest {
    private val model =
        """
        abstract sig Text {}
        one sig ShortText extends Text {}
        abstract sig Kind {}
        one sig RED, GREEN extends Kind {}
        sig Owner { name: one Text, nickname: lone Text, kind: one Kind }
        sig Thing { owner: one Owner, friend: lone Thing }
        """.trimIndent()

    private fun lines(text: String) = toClassDiagram("Toy", text).lines()

    @Test
    fun `toClassDiagram writes a class with an attribute for each field of a value sig`() {
        assertThat(lines(model)).containsSubsequence("class Owner {", "  name : Text", "  nickname : Text [0..1]")
    }

    @Test
    fun `toClassDiagram writes an enum with a constant for each one sig of an abstract sig`() {
        assertThat(lines(model)).containsSubsequence("enum Kind {", "  RED", "  GREEN", "}")
    }

    @Test
    fun `the source end of an arrow has the number of objects that the facts let refer to one object`() {
        val oneThingPerOwner = "$model\nfact OneThingPerOwner { all o: Owner | one owner.o }"

        assertThat(lines(model)).contains("Thing \"*\" --> \"1\" Owner : owner")
        assertThat(lines(oneThingPerOwner)).contains("Thing \"1\" --> \"1\" Owner : owner")
    }

    @Test
    fun `the legend shows whether each assertion holds`() {
        val check = "\nassert NoSelfFriend { no t: Thing | t.friend = t }\ncheck NoSelfFriend"
        val fact = "\nfact NoSelf { no t: Thing | t.friend = t }"

        assertThat(lines(model + check)).contains("| NoSelfFriend | assertion | breaks |")
        assertThat(
            lines(model + fact + check)
        ).contains("| NoSelf | fact | assumed |", "| NoSelfFriend | assertion | holds |")
    }

    @Test
    fun `an abstract sig without one sigs is an abstract class, and a sig that extends a class points to it`() {
        val accounts = "$model\nabstract sig Account { holder: one Owner }\nsig Student, Staff extends Account {}"

        assertThat(lines(accounts)).contains(
            "abstract class Account {",
            "Account <|-- Student",
            "Account <|-- Staff",
            "Account \"*\" --> \"1\" Owner : holder"
        )
    }

    @Test
    fun `a field may have the name of a variable of the runs that derive the multiplicities`() {
        val names =
            "sig Person { t: one Card, s1: lone Card }\nsig Card {}\nfact { all c: Card | one p: Person | p.t = c }"

        assertThat(lines(names)).contains("Person \"1\" --> \"1\" Card : t", "Person \"*\" --> \"0..1\" Card : s1")
    }

    @Test
    fun `with the model name in the caption, the title is the start of the header comment`() {
        val source = toClassDiagram("Toy", "/* The toy model of things (draft). More text. */\n$model")

        assertThat(source.lines()).contains("title Toy model of things")
        assertThat(source.lines().single { it.startsWith("caption ") }).contains("Toy.als", "(scope 4)")
    }

    @Test
    fun `with the model name in the title, the title ends with the file name of the model`() {
        val source =
            toClassDiagram("Toy", "/* The toy model of things. */\n$model", ClassDiagramOptions(ModelNameIn.TITLE))

        assertThat(source.lines()).contains("title Toy model of things (Toy.als)")
        assertThat(source.lines().single { it.startsWith("caption ") }).contains("(scope 4)").doesNotContain("Toy.als")
    }

    @Test
    fun `without a header comment, the title names the classes of the model`() {
        val inTitle = toClassDiagram("Toy", model, ClassDiagramOptions(ModelNameIn.TITLE)).lines()

        assertThat(lines(model)).contains("title Classes of Toy")
        assertThat(inTitle).contains("title Classes of Toy.als")
    }

    @Test
    fun `a sig that the options do not name as a value sig becomes a class`() {
        val withInstant = "$model\nsig Instant {}\nsig Event { at: one Instant }"
        val textOnly = toClassDiagram("Toy", withInstant, ClassDiagramOptions(valueSigs = setOf("Text"))).lines()

        assertThat(lines(withInstant)).contains("  at : Instant").doesNotContain("class Instant {")
        assertThat(textOnly).contains("class Instant {", "Event \"*\" --> \"1\" Instant : at")
    }

    @Test
    fun `classDiagrams writes the source and the SVG of each model, which check then finds current`(
        @TempDir dir: Path
    ) {
        val models = dir.resolve("alloy").createDirectories()
        models.resolve("Toy.als").writeText(model)
        val diagrams = dir.resolve("diagrams")

        val written = classDiagrams(arrayOf("write", "$models", "$diagrams"))

        assertThat(written).isEmpty()
        assertThat(diagrams.resolve("Toy.puml").readText()).contains("class Owner {")
        assertThat(diagrams.resolve("Toy.svg").readText()).startsWith("<svg")
        assertThat(classDiagrams(arrayOf("check", "$models", "$diagrams"))).isEmpty()
    }

    @Test
    fun `check names the task that writes a diagram that differs from its model`(
        @TempDir dir: Path
    ) {
        val models = dir.resolve("alloy").createDirectories()
        models.resolve("Toy.als").writeText(model)
        val diagrams = dir.resolve("diagrams")
        classDiagrams(arrayOf("write", "$models", "$diagrams"))
        models.resolve("Toy.als").writeText("$model\nsig Extra {}")

        val stale = classDiagrams(arrayOf("check", "$models", "$diagrams", "--write-task=:doc:diagrams"))

        assertThat(stale).hasSize(2)
        assertThat(stale[0]).startsWith("${diagrams.resolve("Toy.puml")} ").contains(":doc:diagrams")
        assertThat(stale[1]).startsWith("${diagrams.resolve("Toy.svg")} ").contains(":doc:diagrams")
    }

    @Test
    fun `check names the command of the option write-command, and without an option no build tool`(
        @TempDir dir: Path
    ) {
        val models = dir.resolve("alloy").createDirectories()
        models.resolve("Toy.als").writeText(model)
        val diagrams = dir.resolve("diagrams")
        classDiagrams(arrayOf("write", "$models", "$diagrams"))
        models.resolve("Toy.als").writeText("$model\nsig Extra {}")

        val command =
            classDiagrams(arrayOf("check", "$models", "$diagrams", "--write-command=mvn -q exec:java@diagrams"))
        val plain = classDiagrams(arrayOf("check", "$models", "$diagrams"))

        assertThat(command).hasSize(2).allSatisfy { assertThat(it).contains("`mvn -q exec:java@diagrams`") }
        assertThat(
            plain
        ).hasSize(2).allSatisfy { assertThat(it).contains("write").doesNotContain("gradle", ":models:") }
    }

    @Test
    fun `fails for a class without an instance, as a field of the built-in String gives, and writes no diagram`(
        @TempDir dir: Path
    ) {
        val models = dir.resolve("alloy").createDirectories()
        models.resolve("Library.als").writeText(
            "sig Book { isbn: one String, title: one String }\nsig Loan { book: one Book }\n"
        )
        val diagrams = dir.resolve("diagrams")

        val written = classDiagrams(arrayOf("write", "$models", "$diagrams"))

        assertThat(written).isNotEmpty().allSatisfy { assertThat(it).contains("Library.als", "String", "Text") }
        assertThat(written).anyMatch { "Book" in it }
        assertThat(diagrams.resolve("Library.puml")).doesNotExist()
        assertThatThrownBy { toClassDiagram("Library", models.resolve("Library.als").readText()) }
            .hasMessageContaining("Book")
    }

    @Test
    fun `check fails for each assertion with a counterexample, and write only marks it in the legend`(
        @TempDir dir: Path
    ) {
        val models = dir.resolve("alloy").createDirectories()
        val check = "\nassert NoSelfFriend { no t: Thing | t.friend = t }\ncheck NoSelfFriend"
        models.resolve("Toy.als").writeText(model + check)
        val diagrams = dir.resolve("diagrams")

        val written = classDiagrams(arrayOf("write", "$models", "$diagrams"))
        val problems = classDiagrams(arrayOf("check", "$models", "$diagrams"))

        assertThat(written).isEmpty()
        assertThat(diagrams.resolve("Toy.puml").readText()).contains("| NoSelfFriend | assertion | breaks |")
        assertThat(problems).singleElement().asString().contains("Toy", "NoSelfFriend")
    }

    @Test
    fun `check reports each diagram whose model is gone`(
        @TempDir dir: Path
    ) {
        val models = dir.resolve("alloy").createDirectories()
        models.resolve("Toy.als").writeText(model)
        val diagrams = dir.resolve("diagrams")
        classDiagrams(arrayOf("write", "$models", "$diagrams"))
        diagrams.resolve("Toy.puml").copyTo(diagrams.resolve("Old.puml"))
        diagrams.resolve("Toy.svg").copyTo(diagrams.resolve("Old.svg"))

        val problems = classDiagrams(arrayOf("check", "$models", "$diagrams"))

        assertThat(problems).hasSize(2)
        assertThat(problems[0]).contains("${diagrams.resolve("Old.puml")}")
        assertThat(problems[1]).contains("${diagrams.resolve("Old.svg")}")
    }

    @Test
    fun `check reads the place of the model name and the value sigs from its options`(
        @TempDir dir: Path
    ) {
        val models = dir.resolve("alloy").createDirectories()
        models.resolve("Toy.als").writeText(model)
        val diagrams = dir.resolve("diagrams")
        val options = arrayOf("--model-name-in=title", "--value-sigs=Text")

        classDiagrams(arrayOf("write", "$models", "$diagrams", *options))

        assertThat(diagrams.resolve("Toy.puml").readText()).contains("title Classes of Toy.als")
        assertThat(classDiagrams(arrayOf("check", "$models", "$diagrams", *options))).isEmpty()
        assertThat(classDiagrams(arrayOf("check", "$models", "$diagrams"))).hasSize(2)
    }

    @Test
    fun `classDiagrams refuses an unknown place for the model name`() {
        assertThatThrownBy { classDiagrams(arrayOf("check", "models", "diagrams", "--model-name-in=legend")) }
            .isInstanceOf(IllegalArgumentException::class.java)
            .hasMessageContaining("Unknown place LEGEND")
    }

    @Test
    fun `an attribute shows the multiplicity of its field, and a sequence is ordered`() {
        val owner = "$model\nsig Holder { tags: set Text, names: some Text, history: seq Text }"

        assertThat(lines(owner)).containsSubsequence(
            "class Holder {",
            "  tags : Text [*]",
            "  names : Text [1..*]",
            "  history : Text [*] {seq}",
            "}"
        )
    }

    @Test
    fun `the facts decide whether an object has no, one, or several referrers at the source end of an arrow`() {
        val boxes = "sig Box { owners: set Owner, parts: some Part }\nsig Part {}"
        val everyOwner = "fact EveryOwnerHasABox { all o: Owner | some owners.o }"
        val unshared = "fact PartsAreNotShared { all p: Part | lone parts.p }"
        val parts = "$model\n$boxes\n$everyOwner\n$unshared"

        assertThat(lines(parts)).contains(
            "Box \"1..*\" --> \"*\" Owner : owners",
            "Box \"0..1\" --> \"1..*\" Part : parts"
        )
    }

    @Test
    fun `the legend lists the facts of a model without assertions, and a model without both has no legend`() {
        val fact = "$model\nfact NoSelf { no t: Thing | t.friend = t }"

        assertThat(lines(fact)).containsSubsequence("legend right", "| NoSelf | fact | assumed |", "endlegend")
        assertThat(lines(model)).doesNotContain("legend right", "endlegend")
    }

    @Test
    fun `the title starts with a capital letter, and an empty header comment gives the default title`() {
        assertThat(lines("/* toy model. */\n$model")).contains("title Toy model")
        assertThat(lines("/* */\n$model")).contains("title Classes of Toy")
    }

    @Test
    fun `the option value-sigs ignores empty entries`(
        @TempDir dir: Path
    ) {
        val models = dir.resolve("alloy").createDirectories()
        models.resolve("Bank.als").writeText("sig Money {}\nsig Account { balance: one Money }")
        val diagrams = dir.resolve("diagrams")

        classDiagrams(arrayOf("write", "$models", "$diagrams", "--value-sigs=Money,,"))

        val diagram = diagrams.resolve("Bank.puml").readText().lines()
        assertThat(diagram).contains("  balance : Money").doesNotContain("class Money {")
    }

    @Test
    fun `main writes the diagrams and returns when each is current`(
        @TempDir dir: Path
    ) {
        val models = dir.resolve("alloy").createDirectories()
        models.resolve("Toy.als").writeText(model)
        val diagrams = dir.resolve("diagrams")

        main(arrayOf("write", "$models", "$diagrams"))
        main(arrayOf("check", "$models", "$diagrams"))

        assertThat(diagrams.resolve("Toy.puml").readText()).contains("class Owner {")
    }
}
