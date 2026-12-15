package de.seuhd.codeslop.cli.mutation.pit

import de.seuhd.codeslop.cli.checks.testing.GitRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

/**
 * The changes from the review of the PIT class selection at 4afda3c. Each test applies a patch from
 * `mutation/pit/changes/` to the files of that commit. It supplies the classes of the build after the patch and the
 * mutants of the full run at that commit.
 */
class PitTargetsChangesTest {
    @TempDir
    lateinit var work: Path

    private val detekt = "de.seuhd.codeslop.detekt"
    private val tests = "detekt/src/test/kotlin/de/seuhd/codeslop/detekt"
    private val sources = "de/seuhd/codeslop/detekt"
    private val inlined = $$$"$$$detekt.LineComment$visitKtFile$$inlined"

    private fun resource(name: String): Path =
        Path.of(PitTargetsChangesTest::class.java.getResource("/mutation/pit/changes/$name")!!.toURI())

    private fun detektReport() = PitAdapter().parse(resource("detekt.xml"))

    private val detektMain =
        listOf(
            CompiledClass("$detekt.KDocLength", "$sources/KDocLength.kt"),
            CompiledClass($$"$$detekt.KDocLength$Companion", "$sources/KDocLength.kt"),
            CompiledClass("$detekt.PrivateKDoc", "$sources/PrivateKDoc.kt"),
            CompiledClass("$detekt.LineComment", "$sources/LineComment.kt"),
            CompiledClass($$"$$detekt.LineComment$Companion", "$sources/LineComment.kt"),
            CompiledClass($$"$$inlined$collectDescendantsOfType$default$1", "$sources/psiUtils.kt"),
            CompiledClass($$"$$inlined$collectDescendantsOfType$default$2", "$sources/psiUtils.kt"),
            CompiledClass($$"$$inlined$collectDescendantsOfType$default$3", "$sources/psiUtils.kt")
        )

    private val lineCommentTest = CompiledClass("$detekt.LineCommentTest", "$sources/LineCommentTest.kt", test = true)
    private val unchangedTests =
        listOf(
            CompiledClass("$detekt.KDocLengthTest", "$sources/KDocLengthTest.kt", test = true),
            CompiledClass("$detekt.PrivateKDocTest", "$sources/PrivateKDocTest.kt", test = true),
            lineCommentTest
        )

    private fun repository(vararg files: Pair<String, String>): GitRepository {
        val repository = GitRepository.init(work.resolve("repo"))
        files.forEach { (path, name) -> repository.write(path, Files.readString(resource(name))) }
        return repository
    }

    private fun changesAfter(
        repository: GitRepository,
        patch: String
    ): List<Change> {
        val since = repository.commit("test@example.org", "full run")
        repository.git("apply", resource(patch).toString())
        return checkNotNull(PitTargets.changes(repository.root, since))
    }

    private fun classes(decision: PitTargets.Decision): List<String> = (decision as PitTargets.Decision.Classes).classes

    @Test
    fun `chooses the classes of a test class that moved to a new file, by the name of the class`() {
        val repository =
            repository(
                "$tests/KDocLengthTest.kt" to "KDocLengthTest.kt.txt",
                "$tests/PrivateKDocTest.kt" to "PrivateKDocTest.kt.txt"
            )
        val changes = changesAfter(repository, "merge-tests.patch")
        val testClasses =
            ClassIndex(
                listOf(
                    CompiledClass("$detekt.KDocLengthTest", "$sources/KDocTest.kt", test = true),
                    CompiledClass("$detekt.PrivateKDocTest", "$sources/KDocTest.kt", test = true),
                    lineCommentTest
                )
            )

        val decision =
            PitTargets("detekt", ClassIndex(detektMain), testClasses)
                .decide(detektReport(), changes, unmutated = emptySet())

        assertThat(changes.map { it.status }).containsExactlyInAnyOrder('D', 'D', 'A')
        assertThat(classes(decision)).contains("$detekt.KDocLength", "$detekt.PrivateKDoc")
        assertThat(classes(decision)).doesNotContain("$detekt.LineComment")
    }

    @Test
    fun `chooses the classes in which a subclass killed a mutant with a test method of a changed base class`() {
        val repository = repository("$tests/KDocLengthTest.kt" to "KDocLengthTest.kt.txt")
        repository.git("apply", resource("base-class.patch").toString())
        repository.git("add", "-A")
        val changes = changesAfter(repository, "base-weakened.patch")
        val base = "$detekt.KDocLimitsTest"
        val testClasses =
            ClassIndex(
                listOf(
                    CompiledClass(base, "$sources/KDocLimitsTest.kt", test = true),
                    CompiledClass(
                        "$detekt.KDocLengthTest",
                        "$sources/KDocLengthTest.kt",
                        test = true,
                        shared = false,
                        supertypes = listOf(base)
                    )
                ) + unchangedTests.drop(1)
            )

        val decision =
            PitTargets("detekt", ClassIndex(detektMain), testClasses)
                .decide(detektReport(), changes, unmutated = emptySet())

        assertThat(changes).containsExactly(Change('M', "$tests/KDocLimitsTest.kt"))
        assertThat(classes(decision)).containsExactly("$detekt.KDocLength", $$"$$detekt.KDocLength$Companion")
    }

    @Test
    fun `chooses the classes of a lambda that Kotlin inlined into a changed main file`() {
        val repository = repository("detekt/src/main/kotlin/$sources/LineComment.kt" to "LineComment.kt.txt")
        val changes = changesAfter(repository, "sorted-by.patch")
        val main = ClassIndex(detektMain + CompiledClass($$"$$inlined$sortedBy$1", "$sources/Comparisons.kt"))

        val decision =
            PitTargets("detekt", main, ClassIndex(unchangedTests))
                .decide(detektReport(), changes, unmutated = emptySet())

        assertThat(classes(decision)).containsExactlyInAnyOrder(
            "$detekt.LineComment",
            $$"$$detekt.LineComment$Companion",
            $$"$$inlined$collectDescendantsOfType$default$1",
            $$"$$inlined$collectDescendantsOfType$default$2",
            $$"$$inlined$collectDescendantsOfType$default$3",
            $$"$$inlined$sortedBy$1"
        )
    }

    @Test
    fun `chooses the class with a mutant without a test that a new test names`() {
        val models = "de.seuhd.codeslop.models"
        val changes = changesAfter(repository(), "new-test.patch")
        val main = ClassIndex(listOf(CompiledClass("$models.DiagramsKt", "de/seuhd/codeslop/models/Diagrams.kt")))
        val unchanged =
            listOf("DiagramsTest", "alloy.ClassDiagramTest", "statechart.ChartTest", "statechart.StatechartsTest").map {
                CompiledClass("$models.$it", "de/seuhd/codeslop/models/${it.replace('.', '/')}.kt", test = true)
            }
        val newTest =
            CompiledClass(
                "$models.UnknownDiagramsTest",
                "de/seuhd/codeslop/models/UnknownDiagramsTest.kt",
                test = true,
                references = setOf("$models.DiagramsKt", "org.assertj.core.api.Assertions", "java.nio.file.Path")
            )

        val decision =
            PitTargets("models", main, ClassIndex(unchanged + newTest))
                .decide(PitAdapter().parse(resource("models.xml")), changes, unmutated = emptySet())

        assertThat(changes)
            .containsExactly(Change('A', "models/src/test/kotlin/de/seuhd/codeslop/models/UnknownDiagramsTest.kt"))
        assertThat(classes(decision)).containsExactly("$models.DiagramsKt")
    }
}
