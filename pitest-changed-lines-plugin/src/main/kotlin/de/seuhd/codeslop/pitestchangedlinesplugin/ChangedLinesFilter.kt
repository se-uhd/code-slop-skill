package de.seuhd.codeslop.pitestchangedlinesplugin

import org.pitest.bytecode.analysis.ClassTree
import org.pitest.classinfo.ClassName
import org.pitest.classpath.CodeSource
import org.pitest.mutationtest.build.InterceptorParameters
import org.pitest.mutationtest.build.InterceptorType
import org.pitest.mutationtest.build.MutationInterceptor
import org.pitest.mutationtest.build.MutationInterceptorFactory
import org.pitest.mutationtest.engine.Mutater
import org.pitest.mutationtest.engine.MutationDetails
import org.pitest.plugin.Feature
import org.pitest.plugin.FeatureParameter
import java.nio.file.Path
import kotlin.streams.asSequence

private const val NAME = "CHANGEDLINES"
private const val UNKNOWN_SOURCE = "unknown_source"
private val FILE: FeatureParameter = FeatureParameter.named("file").withDescription("the file of line ranges")

/**
 * Keeps only the mutants on the lines of [ranges]. A mutant maps to a file of the ranges by the package of its class
 * and the name of its source file. The filter fails for a file of the ranges from which no class under test was
 * compiled and for a mutant of a class without a source file, which PIT names `unknown_source`. An input that the
 * filter cannot map therefore fails the run instead of leaving it without mutants.
 */
class ChangedLinesFilter(
    private val ranges: LineRanges
) : MutationInterceptor {
    override fun type(): InterceptorType = InterceptorType.FILTER

    override fun initialise(code: CodeSource) {
        val compiled =
            code
                .codeTrees()
                .asSequence()
                .mapNotNull { tree -> tree.rawNode().sourceFile?.let { fileOf(tree.name(), it) } }
                .toSet()
        val unknown = ranges.files - compiled
        require(unknown.isEmpty()) {
            "No class under test was compiled from ${unknown.sorted()}. The line ranges must name each file by " +
                "its package path and its file name, such as a/b/C.kt, and PIT must target the classes of the file."
        }
    }

    override fun begin(clazz: ClassTree) = Unit

    override fun intercept(
        mutations: Collection<MutationDetails>,
        mutater: Mutater?
    ): Collection<MutationDetails> =
        mutations.filter { mutant ->
            check(mutant.filename != UNKNOWN_SOURCE) {
                "The mutants of the class ${mutant.className} cannot be mapped to lines, because the class has no " +
                    "source file."
            }
            ranges.contains(fileOf(mutant.className, mutant.filename), mutant.lineNumber)
        }

    override fun end() = Unit

    private fun fileOf(
        name: ClassName,
        source: String
    ): String {
        val directory = name.asInternalName().substringBeforeLast('/', "")
        return if (directory.isEmpty()) source else "$directory/$source"
    }
}

/**
 * Creates a [ChangedLinesFilter] for the feature `+CHANGEDLINES(file[<path>])`, with the [LineRanges] in the file at
 * `<path>`. PIT finds the factory as a service, and the feature is off unless the features of a run add it.
 */
class ChangedLinesFilterFactory : MutationInterceptorFactory {
    override fun description(): String = "Keeps only the mutants on the lines that a file of line ranges lists"

    override fun provides(): Feature =
        Feature
            .named(NAME)
            .withOnByDefault(false)
            .withDescription(description())
            .withParameter(FILE)

    override fun createInterceptor(params: InterceptorParameters): MutationInterceptor {
        val file =
            params.getString(FILE).orElseThrow {
                IllegalArgumentException("The feature $NAME must name its file of line ranges, as in $NAME(file[a]).")
            }
        return ChangedLinesFilter(LineRanges.read(Path.of(file)))
    }
}
