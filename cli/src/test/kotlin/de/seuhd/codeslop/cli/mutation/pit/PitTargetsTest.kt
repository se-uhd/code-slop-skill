package de.seuhd.codeslop.cli.mutation.pit

import de.seuhd.codeslop.cli.checks.testing.GitRepository
import de.seuhd.codeslop.cli.mutation.Mutant
import de.seuhd.codeslop.cli.mutation.MutantStatus
import de.seuhd.codeslop.cli.mutation.MutationReport
import de.seuhd.codeslop.cli.util.Glob
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class PitTargetsTest {
    @TempDir
    lateinit var work: Path

    private val main =
        ClassIndex(
            listOf(
                CompiledClass("a.Detector", "a/Detector.kt"),
                CompiledClass($$"a.Detector$Inner", "a/Detector.kt"),
                CompiledClass("a.Lexer", "a/Lexer.kt"),
                CompiledClass("b.Other", "b/Other.kt"),
                CompiledClass("a.Generated", null)
            )
        )
    private val tests =
        ClassIndex(
            listOf(
                CompiledClass("a.DetectorTest", "a/DetectorTest.kt", test = true),
                CompiledClass($$"a.DetectorTest$Nested", "a/DetectorTest.kt", test = true),
                CompiledClass("a.DetectorTestKt", "a/DetectorTest.kt", shared = false),
                CompiledClass("a.LexerTest", "a/LexerTest.kt", test = true),
                CompiledClass("a.LexerTest$1", "a/LexerTest.kt"),
                CompiledClass("a.Probe", "a/LexerTest.kt", shared = false),
                CompiledClass("a.Fixture", "a/Fixture.kt")
            )
        )
    private val targets = PitTargets("cli", main, tests, listOf(Glob("docs/**")))
    private val everyClass = setOf("a.Detector", "a.Lexer", "b.Other", "a.Generated")

    private fun test(
        testClass: String,
        method: String = "m()"
    ) = "$testClass.[engine:junit-jupiter]/[class:$testClass]/[method:$method]"

    private fun mutant(
        file: String,
        status: MutantStatus = MutantStatus.KILLED,
        killing: List<String> = emptyList(),
        covering: List<String> = killing
    ) = Mutant(file, 1, "Negate", status, killing, covering)

    private fun report(vararg mutants: Mutant) =
        MutationReport("pit", mutants.toList(), mutants.flatMap { it.coveringTests + it.killingTests }.distinct())

    private val usual =
        report(
            mutant("a/Detector.kt", killing = listOf(test("a.DetectorTest"))),
            mutant("a/Lexer.kt", killing = listOf(test("a.LexerTest"))),
            mutant("b/Other.kt", MutantStatus.SURVIVED, covering = listOf(test("a.DetectorTest")))
        )

    private fun main(
        path: String,
        status: Char = 'M'
    ) = Change(status, "cli/src/main/kotlin/$path")

    private fun test(
        path: String,
        status: Char
    ) = Change(status, "cli/src/test/kotlin/$path")

    private fun classes(
        report: MutationReport?,
        vararg changes: Change,
        include: List<String> = emptyList(),
        exclude: List<String> = emptyList()
    ): List<String>? =
        (targets.decide(report, changes.toList(), include, exclude, everyClass) as? PitTargets.Decision.Classes)
            ?.classes

    @Test
    fun `runs every class without a report or a commit that Git knows`() {
        assertThat(
            targets.decide(null, listOf(main("a/Detector.kt")))
        ).isInstanceOf(PitTargets.Decision.All::class.java)
        assertThat(targets.decide(usual, null)).isInstanceOf(PitTargets.Decision.All::class.java)
    }

    @Test
    fun `mutates every class of a changed main file and none of a deleted one`() {
        assertThat(classes(usual, main("a/Detector.kt"), main("a/Gone.kt", 'D')))
            .containsExactly("a.Detector", $$"a.Detector$Inner")
        assertThat(classes(usual, main("a/Lexer.kt", 'A'))).containsExactly("a.Lexer")
    }

    @Test
    fun `runs every class for a changed main file that no class comes from`() {
        assertThat(classes(usual, main("a/New.kt", 'A'))).isNull()
        assertThat(classes(usual, main("a/notes.txt"))).isNull()
    }

    @Test
    fun `mutates the classes in which a changed test killed a mutant`() {
        val nested = "a.DetectorTest.[engine:junit-jupiter]/[class:a.DetectorTest]/[nested-class:Nested]/[method:m()]"
        val report =
            report(
                mutant("a/Detector.kt", killing = listOf(nested)),
                mutant("a/Lexer.kt", killing = listOf(test("a.LexerTest")))
            )

        assertThat(classes(report, test("a/DetectorTest.kt", 'M'))).containsExactly("a.Detector", $$"a.Detector$Inner")
        assertThat(classes(report, test("a/LexerTest.kt", 'M'))).containsExactly("a.Lexer")
    }

    @Test
    fun `mutates the classes in which a deleted test killed a mutant`() {
        val report =
            report(
                mutant("a/Lexer.kt", killing = listOf(test("a.GoneTest"))),
                mutant("b/Other.kt", killing = listOf(test("a.LexerTest")))
            )

        assertThat(classes(report, test("a/GoneTest.kt", 'D'))).containsExactly("a.Lexer")
    }

    @Test
    fun `runs every class for an empty report, without the list of the full run, or for a class that it misses`() {
        val lexer = listOf(main("a/Lexer.kt"))
        val partial =
            report(
                mutant("a/Detector.kt", killing = listOf(test("a.DetectorTest"))),
                mutant("a/Lexer.kt", killing = listOf(test("a.LexerTest")))
            )
        val changedTest = listOf(test("a/LexerTest.kt", 'M'))

        assertThat(targets.decide(report(), lexer, unmutated = everyClass))
            .isInstanceOf(PitTargets.Decision.All::class.java)
        assertThat(targets.decide(usual, lexer)).isInstanceOf(PitTargets.Decision.All::class.java)
        assertThat(targets.decide(partial, changedTest, unmutated = setOf("a.Generated")))
            .isInstanceOf(PitTargets.Decision.All::class.java)
        assertThat(targets.decide(partial, changedTest, unmutated = setOf("a.Generated", "b.Other")))
            .isEqualTo(PitTargets.Decision.Classes(listOf("a.Lexer")))
        assertThat(targets.decide(partial, changedTest + main("b/Other.kt"), unmutated = setOf("a.Generated")))
            .isEqualTo(PitTargets.Decision.Classes(listOf("a.Lexer", "b.Other")))
        assertThat(targets.decide(partial, changedTest, include = listOf("a.*"), unmutated = setOf("a.Generated")))
            .isEqualTo(PitTargets.Decision.Classes(listOf("a.Lexer")))
    }

    @Test
    fun `lists the top-level classes of the group without a mutant in the report`() {
        val detector = report(mutant("a/Detector.kt"))
        val inlined =
            Mutant("a/Comparisons.kt", 1, "Negate", MutantStatus.KILLED, unit = $$$"a.Lexer$f$$inlined$sortedBy$1")

        assertThat(targets.unmutated(usual)).containsExactly("a.Generated")
        assertThat(targets.unmutated(detector)).containsExactly("a.Generated", "a.Lexer", "b.Other")
        assertThat(targets.unmutated(detector, exclude = listOf("a.*"))).containsExactly("b.Other")
        assertThat(targets.unmutated(report(inlined))).containsExactly("a.Detector", "a.Generated", "b.Other")
    }

    @Test
    fun `chooses the classes in which a subclass of a changed test class killed a mutant`() {
        val inheriting =
            ClassIndex(
                listOf(
                    CompiledClass("a.Contract", "a/Contract.kt", test = true),
                    CompiledClass("a.BaseTest", "a/BaseTest.kt", test = true, supertypes = listOf("a.Contract")),
                    CompiledClass($$"a.BaseTest$Inner", "a/BaseTest.kt", test = true),
                    CompiledClass(
                        "a.DetectorTest",
                        "a/DetectorTest.kt",
                        test = true,
                        shared = false,
                        supertypes = listOf("a.BaseTest")
                    ),
                    CompiledClass(
                        $$"a.LexerTest$Nested",
                        "a/LexerTest.kt",
                        test = true,
                        shared = false,
                        supertypes = listOf($$"a.BaseTest$Inner")
                    ),
                    CompiledClass("a.LexerTest", "a/LexerTest.kt", test = true)
                )
            )
        val selection = PitTargets("cli", main, inheriting)

        val throughInterface = selection.decide(usual, listOf(test("a/Contract.kt", 'M')), unmutated = everyClass)
        val throughNested = selection.decide(usual, listOf(test("a/BaseTest.kt", 'M')), unmutated = everyClass)

        assertThat(throughInterface).isEqualTo(PitTargets.Decision.Classes(listOf("a.Detector", $$"a.Detector$Inner")))
        assertThat((throughNested as PitTargets.Decision.Classes).classes)
            .containsExactly("a.Detector", $$"a.Detector$Inner", "a.Lexer")
    }

    @Test
    fun `chooses a class with a mutant without a test that a changed test names, and no other class it names`() {
        val naming =
            ClassIndex(
                listOf(
                    CompiledClass("a.NewTest", "a/NewTest.kt", test = true, references = setOf("a.Lexer", "b.Other")),
                    CompiledClass("a.NewTest$1", "a/NewTest.kt", references = setOf($$"a.Detector$Inner")),
                    CompiledClass("a.LexerTest", "a/LexerTest.kt", test = true)
                )
            )
        val lexerTest = listOf(test("a.LexerTest"))
        val withoutTest =
            report(
                mutant("a/Detector.kt", MutantStatus.NO_COVERAGE),
                mutant("a/Lexer.kt", killing = lexerTest),
                mutant("b/Other.kt", killing = lexerTest)
            )

        val decision =
            PitTargets("cli", main, naming)
                .decide(withoutTest, listOf(test("a/NewTest.kt", 'A')), unmutated = everyClass)

        assertThat(decision).isEqualTo(PitTargets.Decision.Classes(listOf("a.Detector", $$"a.Detector$Inner")))
    }

    @Test
    fun `runs every class for an added test file with a class that other tests can use`() {
        assertThat(classes(usual, test("a/Fixture.kt", 'A'))).isNull()
    }

    @Test
    fun `leaves out a changed test that did not kill a mutant and a new test that names only classes with tests`() {
        assertThat(classes(usual, test("a/NewTest.kt", 'A'))).isEmpty()
        val survived = report(mutant("b/Other.kt", MutantStatus.SURVIVED, covering = listOf(test("a.LexerTest"))))
        assertThat(classes(survived, test("a/LexerTest.kt", 'M'))).isEmpty()
    }

    @Test
    fun `runs every class when a changed test file holds a class that other tests can use`() {
        assertThat(classes(usual, test("a/Fixture.kt", 'M'))).isNull()
        assertThat(classes(usual, test("a/LexerTest.kt", 'M'))).containsExactly("a.Lexer")
    }

    @Test
    fun `runs every class for a resource or a file outside the sources, unless it is ignored`() {
        listOf("cli/src/main/resources/rules.toml", "cli/src/test/resources/fixture.kt", "cli/build.gradle.kts")
            .forEach { assertThat(classes(usual, Change('M', it))).describedAs(it).isNull() }
        assertThat(classes(usual, Change('M', "docs/design.md"))).isEmpty()
    }

    @Test
    fun `mutates a detected mutant without named tests once a test file that can hold its killer changed`() {
        val unnamed = report(mutant("b/Other.kt", MutantStatus.TIMED_OUT), mutant("a/Lexer.kt", MutantStatus.SURVIVED))

        assertThat(classes(unnamed, test("a/Helper.kt", 'D'))).containsExactly("b.Other")
        assertThat(classes(unnamed, test("a/LexerTest.kt", 'M'))).containsExactly("b.Other")
        assertThat(classes(unnamed, main("a/Lexer.kt"))).containsExactly("a.Lexer")
        assertThat(classes(unnamed, test("a/NewTest.kt", 'A'))).isEmpty()
    }

    @Test
    fun `mutates a detected mutant without named tests when a named test class moved to a new file`() {
        val moved =
            ClassIndex(
                listOf(
                    CompiledClass("a.LexerTest", "a/Moved.kt", test = true),
                    CompiledClass("a.NewTest", "a/NewTest.kt", test = true)
                )
            )
        val unnamed =
            report(
                mutant("b/Other.kt", MutantStatus.TIMED_OUT),
                mutant("a/Lexer.kt", killing = listOf(test("a.LexerTest")))
            )
        val selection = PitTargets("cli", main, moved)

        val afterMove = selection.decide(unnamed, listOf(test("a/Moved.kt", 'A')), unmutated = everyClass)
        val afterNewTest = selection.decide(unnamed, listOf(test("a/NewTest.kt", 'A')), unmutated = everyClass)

        assertThat(afterMove).isEqualTo(PitTargets.Decision.Classes(listOf("a.Lexer", "b.Other")))
        assertThat(afterNewTest).isEqualTo(PitTargets.Decision.Classes(emptyList()))
    }

    @Test
    fun `reads the covering tests of a detected mutant that does not name a killing test`() {
        val timedOut = report(mutant("b/Other.kt", MutantStatus.TIMED_OUT, covering = listOf(test("a.LexerTest"))))

        assertThat(classes(timedOut, test("a/LexerTest.kt", 'M'))).containsExactly("b.Other")
        assertThat(classes(timedOut, test("a/DetectorTest.kt", 'M'))).isEmpty()
    }

    @Test
    fun `mutates a detected mutant with a test name without a class once any test file changed`() {
        val unknown = report(mutant("b/Other.kt", killing = listOf(test("a.LexerTest"), "unknown")))

        assertThat(classes(unknown, test("a/DetectorTest.kt", 'M'))).containsExactly("b.Other")
        assertThat(classes(unknown, Change('M', "docs/design.md"))).isEmpty()
    }

    @Test
    fun `keeps the classes that the globs of the job include and do not exclude`() {
        val changes = arrayOf(main("a/Detector.kt"), main("b/Other.kt"))

        assertThat(classes(usual, *changes, include = listOf("a.*")))
            .containsExactly("a.Detector", $$"a.Detector$Inner")
        assertThat(classes(usual, *changes, exclude = listOf("a.Detector$*"))).containsExactly("a.Detector", "b.Other")
        assertThat(classes(usual, *changes, include = listOf("?.Other"))).containsExactly("b.Other")
    }

    @Test
    fun `reads the sources of a project in the root of the repository`() {
        val root = PitTargets("", main, tests)

        val decision = root.decide(usual, listOf(Change('M', "src/main/java/a/Lexer.kt")), unmutated = everyClass)

        assertThat(decision).isEqualTo(PitTargets.Decision.Classes(listOf("a.Lexer")))
    }

    @Test
    fun `names the top-level class of a test`() {
        assertThat(
            listOf(
                test("a.BTest"),
                $$"a.BTest$Inner.[engine:junit-jupiter]/[method:x()]",
                "a.BTest.method",
                "plain",
                ""
            ).map(PitTargets::testClass)
        ).containsExactly("a.BTest", "a.BTest", "a.BTest", null, null)
    }

    @Test
    fun `lists the files that differ from a commit, untracked ones too, and nothing for an unknown commit`() {
        val repository = GitRepository.init(work.resolve("repo"))
        repository.write("cli/src/main/kotlin/a/A.kt", "class A\n")
        repository.write("cli/src/main/kotlin/a/B.kt", "class B\n")
        val since = repository.commit("test@example.org", "first")
        repository.write("cli/src/main/kotlin/a/A.kt", "class A2\n")
        repository.git("rm", "-q", "cli/src/main/kotlin/a/B.kt")
        repository.write("cli/src/main/kotlin/a/C.kt", "class C\n")
        repository.write("cli/src/main/kotlin/a/D.kt", "class D\n")
        repository.git("rm", "-q", "--cached", "cli/src/main/kotlin/a/D.kt")

        assertThat(PitTargets.changes(repository.root, since)).containsExactlyInAnyOrder(
            Change('M', "cli/src/main/kotlin/a/A.kt"),
            Change('D', "cli/src/main/kotlin/a/B.kt"),
            Change('A', "cli/src/main/kotlin/a/C.kt"),
            Change('A', "cli/src/main/kotlin/a/D.kt")
        )
        assertThat(PitTargets.changes(repository.root, "0000000000000000000000000000000000000000")).isNull()
        assertThat(PitTargets.changes(work.resolve("missing"), since)).isNull()
    }

    @Test
    fun `reads the classes of a project from the class files of its build`() {
        val classes = Files.createDirectories(work.resolve("cli/build/classes/kotlin/main/a"))
        Files.copy(
            Path.of(ClassIndex::class.java.getResource("ClassIndex.class")!!.toURI()),
            classes.resolve("Index.class")
        )

        val selection = PitTargets.forProject(work, "cli", listOf("docs/**"))
        val decision =
            selection.decide(
                usual,
                listOf(Change('M', "cli/src/main/kotlin/de/seuhd/codeslop/cli/mutation/pit/ClassIndex.kt")),
                unmutated = emptySet()
            )

        assertThat(decision).isEqualTo(PitTargets.Decision.Classes(listOf(ClassIndex::class.java.name)))
    }

    @Test
    fun `reads the classes of a Maven project from target classes, and names the class directories without a class`() {
        val classes = Files.createDirectories(work.resolve("lib/target/classes/a"))
        Files.copy(
            Path.of(ClassIndex::class.java.getResource("ClassIndex.class")!!.toURI()),
            classes.resolve("Index.class")
        )
        val selection = PitTargets.forProject(work, "lib")

        val found =
            selection.decide(
                usual,
                listOf(Change('M', "lib/src/main/kotlin/de/seuhd/codeslop/cli/mutation/pit/ClassIndex.kt")),
                unmutated = emptySet()
            )
        val unmutated = setOf(ClassIndex::class.java.name)
        val missing =
            selection.decide(
                usual,
                listOf(Change('M', "lib/src/main/java/a/Gone.java")),
                unmutated = unmutated
            )

        assertThat(found).isEqualTo(PitTargets.Decision.Classes(listOf(ClassIndex::class.java.name)))
        assertThat((missing as PitTargets.Decision.All).reason).contains("build/classes", "target/classes", "Gone.java")
    }
}
