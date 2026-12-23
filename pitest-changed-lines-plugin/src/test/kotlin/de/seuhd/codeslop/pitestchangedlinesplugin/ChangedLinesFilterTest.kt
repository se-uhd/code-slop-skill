package de.seuhd.codeslop.pitestchangedlinesplugin

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.objectweb.asm.tree.ClassNode
import org.pitest.bytecode.analysis.ClassTree
import org.pitest.classinfo.ClassName
import org.pitest.classpath.CodeSource
import org.pitest.mutationtest.build.InterceptorParameters
import org.pitest.mutationtest.build.InterceptorType
import org.pitest.mutationtest.build.MutationInterceptor
import org.pitest.mutationtest.build.MutationInterceptorFactory
import org.pitest.mutationtest.engine.Location
import org.pitest.mutationtest.engine.MutationDetails
import org.pitest.mutationtest.engine.MutationIdentifier
import org.pitest.plugin.FeatureSetting
import org.pitest.plugin.ToggleStatus
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.nio.file.Path
import java.util.ServiceLoader

/**
 * The filter as PIT runs it: found as a service, created for the feature `+CHANGEDLINES(file[<path>])`, given the
 * classes under test, and then called for the mutants of each class.
 */
class ChangedLinesFilterTest {
    @TempDir
    lateinit var work: Path

    private val factory: MutationInterceptorFactory =
        ServiceLoader.load(MutationInterceptorFactory::class.java).single { it.provides().name() == "changedlines" }

    private fun parameters(setting: FeatureSetting) = InterceptorParameters(setting, null, null, null, null, null, null)

    private fun filter(vararg lines: String): MutationInterceptor {
        val file = Files.write(work.resolve("cli.lines"), lines.toList())
        val setting = FeatureSetting("CHANGEDLINES", ToggleStatus.ACTIVATE, mapOf("file" to listOf(file.toString())))
        return factory.createInterceptor(parameters(setting))
    }

    private fun tree(
        name: String,
        source: String?
    ): ClassTree =
        ClassTree(
            ClassNode().apply {
                this.name = name
                sourceFile = source
            }
        )

    private fun code(vararg trees: ClassTree): CodeSource =
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(CodeSource::class.java)) { _, method, _ ->
            if (method.name != "codeTrees") throw UnsupportedOperationException(method.name)
            trees.toList().stream()
        } as CodeSource

    private fun mutant(
        name: String,
        source: String?,
        line: Int
    ): MutationDetails {
        val location = Location(ClassName.fromString(name), "run", "()V")
        return MutationDetails(MutationIdentifier(location, line, "MATH"), source, "mutant", line, 0)
    }

    private fun keptLines(
        filter: MutationInterceptor,
        tree: ClassTree,
        vararg mutants: MutationDetails
    ): List<Pair<String, Int>> {
        filter.begin(tree)
        val kept = filter.intercept(mutants.toList(), null)
        filter.end()
        return kept.map { it.className.asJavaName() to it.lineNumber }
    }

    @Test
    fun `is a filter of mutants that PIT runs only when the features of a run add it`() {
        assertThat(factory.provides().isOnByDefault).isFalse()
        assertThat(factory.provides().description()).isEqualTo(factory.description()).isNotBlank()
        assertThat(filter("a/b/C.kt 1").type()).isEqualTo(InterceptorType.FILTER)
    }

    @Test
    fun `keeps only the mutants on the changed lines of the source file of their class`() {
        val filter = filter("a/b/C.kt 3-5,9")
        val tree = tree("a/b/C", "C.kt")
        filter.initialise(code(tree, tree("a/b/E", "E.kt"), tree("a/b/G", null)))

        val kept =
            keptLines(
                filter,
                tree,
                mutant("a.b.C", "C.kt", 4),
                mutant($$"a.b.C$D", "C.kt", 9),
                mutant("a.b.C", "C.kt", 6),
                mutant("a.b.C", "C.kt", 120),
                mutant("a.b.E", "E.kt", 4),
                mutant("x.C", "C.kt", 4)
            )

        assertThat(kept).containsExactly("a.b.C" to 4, $$"a.b.C$D" to 9)
    }

    @Test
    fun `maps a class of the default package by the name of its source file`() {
        val filter = filter("Top.kt 1-2")
        val tree = tree("Top", "Top.kt")
        filter.initialise(code(tree))

        val kept = keptLines(filter, tree, mutant("Top", "Top.kt", 2), mutant("Top", "Top.kt", 3))

        assertThat(kept).containsExactly("Top" to 2)
    }

    @Test
    fun `refuses a file of the ranges from which no class under test was compiled`() {
        val filter = filter("a/b/C.kt 3", "cli/src/main/kotlin/a/b/C.kt 3")

        assertThatThrownBy { filter.initialise(code(tree("a/b/C", "C.kt"))) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `refuses a mutant of a class without a source file`() {
        val filter = filter("a/b/C.kt 3")
        val tree = tree("a/b/C", "C.kt")
        filter.initialise(code(tree))

        assertThatThrownBy { keptLines(filter, tree, mutant("a.b.C", null, 3)) }
            .isInstanceOf(IllegalStateException::class.java)
    }

    @Test
    fun `refuses the feature without a file of line ranges`() {
        val setting = FeatureSetting("CHANGEDLINES", ToggleStatus.ACTIVATE, emptyMap())

        assertThatThrownBy { factory.createInterceptor(parameters(setting)) }
            .isInstanceOf(IllegalArgumentException::class.java)
    }
}
