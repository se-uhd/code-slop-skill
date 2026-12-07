package de.seuhd.codeslop.cli.mutation.pit

import de.seuhd.codeslop.cli.mutation.Mutant
import de.seuhd.codeslop.cli.mutation.MutantStatus
import de.seuhd.codeslop.cli.mutation.MutationReport
import de.seuhd.codeslop.cli.util.Glob
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** The choice of the classes of PIT for a changed file outside the sources, with the record of the reads (ADR 020). */
class PitTargetsReadsTest {
    private val main =
        ClassIndex(
            listOf(
                CompiledClass("a.Detector", "a/Detector.kt"),
                CompiledClass("a.Lexer", "a/Lexer.kt"),
                CompiledClass("b.Other", "b/Other.kt")
            )
        )
    private val tests =
        ClassIndex(
            listOf(
                CompiledClass("a.DetectorTest", "a/DetectorTest.kt", test = true),
                CompiledClass("a.LexerTest", "a/LexerTest.kt", test = true),
                CompiledClass("a.HookTest", "a/HookTest.kt", test = true),
                CompiledClass("a.NewTest", "a/NewTest.kt", test = true)
            )
        )
    private val everyClass = setOf("a.Detector", "a.Lexer", "b.Other")

    private fun test(testClass: String) = "$testClass.[engine:junit-jupiter]/[class:$testClass]/[method:m()]"

    private val report =
        MutationReport(
            "pit",
            listOf(
                Mutant("a/Detector.kt", 1, "Negate", MutantStatus.KILLED, listOf(test("a.DetectorTest"))),
                Mutant("a/Lexer.kt", 1, "Negate", MutantStatus.KILLED, listOf(test("a.LexerTest"))),
                Mutant("b/Other.kt", 1, "Negate", MutantStatus.KILLED, listOf(test("a.HookTest")))
            ),
            listOf(test("a.DetectorTest"), test("a.LexerTest"), test("a.HookTest"))
        )

    private val reads =
        TestReads(
            listOf(
                "a.LexerTest" to "plugins/code-slop/rules/writing.toml",
                "a.DetectorTest" to "docs/catalog/tests.md",
                "a.DetectorTest" to "plugins/code-slop/profiles/kotlin/profile.toml"
            )
        )

    private val withProcess = TestReads(listOf("a.LexerTest" to "docs/catalog/tests.md", "a.HookTest" to "*"))

    private fun decide(
        record: TestReads?,
        vararg changes: Change
    ): PitTargets.Decision =
        PitTargets("cli", main, tests, listOf(Glob("docs/**"), Glob("scripts/**")), record)
            .decide(report, changes.toList(), unmutated = everyClass)

    private fun classes(
        record: TestReads?,
        vararg changes: Change
    ): List<String>? = (decide(record, *changes) as? PitTargets.Decision.Classes)?.classes

    @Test
    fun `chooses the classes of the test classes that read a changed or deleted file`() {
        assertThat(classes(reads, Change('M', "plugins/code-slop/rules/writing.toml"))).containsExactly("a.Lexer")
        assertThat(classes(reads, Change('D', "docs/catalog/tests.md"))).containsExactly("a.Detector")
    }

    @Test
    fun `chooses for a new file the readers of its folder, or of the nearest parent folder with a read`() {
        assertThat(classes(reads, Change('A', "plugins/code-slop/rules/review.toml"))).containsExactly("a.Lexer")
        assertThat(classes(reads, Change('A', "plugins/code-slop/skills/new/SKILL.md")))
            .containsExactly("a.Detector", "a.Lexer")
        assertThat(classes(reads, Change('A', "docs/catalog/new/x.md"))).containsExactly("a.Detector")
        assertThat(classes(reads, Change('A', "LICENSE.txt"))).containsExactly("a.Detector", "a.Lexer")
    }

    @Test
    fun `leaves out a changed file that no test class reads and that is ignored, but not a new one in a read folder`() {
        assertThat(classes(reads, Change('M', "docs/design.md"), Change('D', "scripts/pit-job.sh"))).isEmpty()
        assertThat(classes(reads, Change('A', "docs/new.md"))).containsExactly("a.Detector")
    }

    @Test
    fun `runs every class for a changed file that no test class reads and that is not ignored`() {
        val build = decide(reads, Change('M', "cli/build.gradle.kts"))
        val rule = decide(reads, Change('M', "plugins/code-slop/rules/commits.toml"))

        assertThat((build as PitTargets.Decision.All).reason).contains("cli/build.gradle.kts")
        assertThat(rule).isInstanceOf(PitTargets.Decision.All::class.java)
        assertThat(decide(TestReads(emptyList()), Change('A', "plugins/new.toml")))
            .isInstanceOf(PitTargets.Decision.All::class.java)
    }

    @Test
    fun `adds the test classes that started a process to the readers of a read or an ignored file`() {
        assertThat(classes(withProcess, Change('M', "docs/catalog/tests.md"))).containsExactly("a.Lexer", "b.Other")
        assertThat(classes(withProcess, Change('M', "scripts/pit-job.sh"))).containsExactly("b.Other")
        assertThat(decide(withProcess, Change('M', "cli/build.gradle.kts")))
            .isInstanceOf(PitTargets.Decision.All::class.java)
    }

    @Test
    fun `chooses a detected mutant without a named test only when a changed or reading test class loads its class`() {
        val timedOut =
            MutationReport(
                "pit",
                listOf(
                    Mutant("a/Detector.kt", 1, "Negate", MutantStatus.KILLED, listOf(test("a.DetectorTest"))),
                    Mutant("a/Lexer.kt", 1, "Negate", MutantStatus.TIMED_OUT),
                    Mutant("b/Other.kt", 1, "Negate", MutantStatus.TIMED_OUT)
                ),
                listOf(test("a.DetectorTest"))
            )
        val record =
            TestReads(
                listOf("a.DetectorTest" to "docs/catalog/tests.md"),
                listOf("a.DetectorTest" to "a.Detector", "a.DetectorTest" to "b.Other", "a.LexerTest" to "a.Lexer")
            )

        fun decide(
            change: String,
            reads: TestReads?
        ) = PitTargets(
            "cli",
            main,
            tests,
            reads = reads
        ).decide(timedOut, listOf(Change('M', change)), unmutated = everyClass)

        assertThat(decide("docs/catalog/tests.md", record))
            .isEqualTo(PitTargets.Decision.Classes(listOf("a.Detector", "b.Other"), listOf("a.DetectorTest")))
        assertThat(decide("cli/src/test/kotlin/a/LexerTest.kt", record))
            .isEqualTo(PitTargets.Decision.Classes(listOf("a.Lexer"), listOf("a.LexerTest")))
        assertThat((decide("cli/src/test/kotlin/a/LexerTest.kt", null) as PitTargets.Decision.Classes).classes)
            .containsExactly("a.Lexer", "b.Other")
    }

    private val loads =
        listOf("a.LexerTest" to "a.Lexer", "a.HookTest" to "b.Other", "a.DetectorTest" to "a.Detector")

    private fun tests(
        record: TestReads?,
        vararg changes: Change
    ): List<String>? = (decide(record, *changes) as? PitTargets.Decision.Classes)?.tests

    @Test
    fun `runs the test classes that load a target class or a class of a changed main file`() {
        val record = TestReads(emptyList(), loads)

        assertThat(tests(record, Change('M', "cli/src/main/kotlin/a/Lexer.kt"))).containsExactly("a.LexerTest")
        assertThat(tests(record, Change('M', "cli/src/main/kotlin/a/Detector.kt"))).containsExactly("a.DetectorTest")
    }

    @Test
    fun `runs the changed and added test classes and the test classes that read a changed file`() {
        val record = TestReads(listOf("a.DetectorTest" to "docs/catalog/tests.md"), loads)

        assertThat(tests(record, Change('M', "cli/src/test/kotlin/a/HookTest.kt"))).containsExactly("a.HookTest")
        assertThat(tests(record, Change('A', "cli/src/test/kotlin/a/NewTest.kt"))).containsExactly("a.NewTest")
        assertThat(tests(record, Change('M', "docs/catalog/tests.md"))).containsExactly("a.DetectorTest")
        assertThat(tests(record, Change('D', "cli/src/test/kotlin/a/GoneTest.kt"))).isEmpty()
    }

    @Test
    fun `runs the test classes that loaded a class that the build no longer has`() {
        val record = TestReads(emptyList(), loads + ("a.HookTest" to "a.Gone"))

        assertThat(tests(record, Change('D', "cli/src/main/kotlin/a/Gone.kt"))).containsExactly("a.HookTest")
        assertThat(tests(record, Change('M', "cli/src/main/kotlin/a/Lexer.kt")))
            .containsExactly("a.HookTest", "a.LexerTest")
    }

    @Test
    fun `runs every test without a record and lists the loaders of the classes of a group for a local run`() {
        val record = TestReads(emptyList(), loads)

        assertThat(tests(null, Change('M', "cli/src/main/kotlin/a/Lexer.kt"))).isEmpty()
        assertThat(record.loaders(main.topLevelsIn(listOf("a.*"))))
            .containsExactlyInAnyOrder("a.DetectorTest", "a.LexerTest")
        assertThat(record.loaders(main.topLevelsIn(listOf("a.*", "b.*"), listOf("a.D*"))))
            .containsExactlyInAnyOrder("a.HookTest", "a.LexerTest")
        assertThat(record.loaders(main.topLevelsIn(listOf("c.*")))).isEmpty()
    }

    @Test
    fun `runs the test classes of the classes that a shard picks, with the changed test classes`() {
        val record = TestReads(emptyList(), listOf("a.DetectorTest" to "a.Detector", "a.HookTest" to "a.Lexer"))
        val changes =
            listOf(
                Change('M', "cli/src/test/kotlin/a/DetectorTest.kt"),
                Change('M', "cli/src/test/kotlin/a/LexerTest.kt")
            )
        val selection = PitTargets("cli", main, tests, reads = record)

        val whole = selection.decide(report, changes, unmutated = everyClass)
        val shard = selection.decide(report, changes, unmutated = everyClass) { chosen -> chosen.take(1) }

        assertThat(whole)
            .isEqualTo(
                PitTargets.Decision.Classes(
                    listOf("a.Detector", "a.Lexer"),
                    listOf("a.DetectorTest", "a.HookTest", "a.LexerTest")
                )
            )
        assertThat(
            shard
        ).isEqualTo(PitTargets.Decision.Classes(listOf("a.Detector"), listOf("a.DetectorTest", "a.LexerTest")))
    }

    @Test
    fun `keeps the choice without a record`() {
        assertThat(classes(null, Change('M', "docs/catalog/tests.md"))).isEmpty()
        assertThat(decide(null, Change('M', "plugins/code-slop/rules/writing.toml")))
            .isInstanceOf(PitTargets.Decision.All::class.java)
    }
}
