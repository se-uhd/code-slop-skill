package de.seuhd.codeslop.cli.mutation.pit

import de.seuhd.codeslop.cli.mutation.Mutant
import de.seuhd.codeslop.cli.mutation.MutantStatus
import de.seuhd.codeslop.cli.mutation.MutationReport
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.Glob
import java.nio.file.Path

/** A file that changed since the full run, with its [status] in `git diff`: `A`, `M`, or `D`. */
data class Change(
    val status: Char,
    val path: String
)

/**
 * Chooses the classes of the subproject [project] that PIT mutates after a change, from the report of the full run and
 * the classes of the change ([main], [tests]). They are the classes of each changed main file, and those in which a
 * changed or deleted test killed a mutant. A change outside the sources, unless [ignored], needs the full run, and so
 * does a changed test file that holds a class that other tests can use (ADR 011).
 */
class PitTargets(
    private val project: String,
    private val main: ClassIndex,
    private val tests: ClassIndex,
    private val ignored: List<Glob> = emptyList()
) {
    sealed interface Decision {
        /** Run PIT over every class of the group, because of [reason]. */
        data class All(
            val reason: String
        ) : Decision

        /** Run PIT over [classes], the classes of the group that the change can affect, or over none. */
        data class Classes(
            val classes: List<String>
        ) : Decision
    }

    private sealed interface Effect {
        data class Full(
            val reason: String
        ) : Effect

        data class Mutated(
            val classes: List<String>
        ) : Effect

        data class Tested(
            val testClasses: List<String>
        ) : Effect
    }

    /** The decision for [changes] since the full run of [report], for the classes that pass [include] and [exclude]. */
    fun decide(
        report: MutationReport?,
        changes: List<Change>?,
        include: List<String> = emptyList(),
        exclude: List<String> = emptyList()
    ): Decision {
        val effects = changes?.mapNotNull(::effect)
        val full = effects?.filterIsInstance<Effect.Full>()?.firstOrNull()
        return when {
            report == null -> {
                Decision.All("no report of a full run can be read")
            }

            effects == null -> {
                Decision.All("Git knows no commit of the full run")
            }

            full != null -> {
                Decision.All(full.reason)
            }

            else -> {
                val tested = effects.filterIsInstance<Effect.Tested>()
                val gone = report.tests.mapNotNull(::testClass).filterNot(tests::hasTopLevel)
                val changedTests = (tested.flatMap { it.testClasses } + gone).toSet()
                val killedIn =
                    report.mutants
                        .filter { it.detected() && responsible(it, changedTests, tested.isNotEmpty()) }
                        .flatMap { mutant -> main.ofSource(mutant.file).map { it.name } }
                val mutated = effects.filterIsInstance<Effect.Mutated>().flatMap { it.classes }
                Decision.Classes((mutated + killedIn).filter { allowed(it, include, exclude) }.distinct().sorted())
            }
        }
    }

    private fun effect(change: Change): Effect? {
        val mainSource = source(change.path, MAIN_ROOTS)
        val testSource = source(change.path, TEST_ROOTS)
        return when {
            mainSource != null -> mainEffect(change, mainSource)
            testSource != null -> testEffect(change, testSource)
            ignored.any { it.matches(change.path) } -> null
            else -> Effect.Full("${change.path} changed, and no class shows what it affects")
        }
    }

    private fun mainEffect(
        change: Change,
        source: String
    ): Effect? {
        val classes = main.ofSource(source).map { it.name }
        return when {
            change.status == DELETED -> null
            classes.isEmpty() -> Effect.Full("no class of the build comes from ${change.path}")
            else -> Effect.Mutated(classes)
        }
    }

    private fun testEffect(
        change: Change,
        source: String
    ): Effect? {
        val groups = tests.ofSource(source).groupBy { it.topLevel }
        val shared =
            groups.entries.firstOrNull { (_, classes) -> classes.none { it.test } && classes.any { it.shared } }
        return when {
            change.status == ADDED -> null
            shared != null -> Effect.Full("${change.path} holds ${shared.key}, which other tests can use")
            else -> Effect.Tested(groups.filterValues { classes -> classes.any { it.test } }.keys.toList())
        }
    }

    private fun source(
        path: String,
        roots: List<String>
    ): String? {
        val prefix = if (project.isEmpty()) "" else "${project.trimEnd('/')}/"
        return roots
            .firstNotNullOfOrNull { root -> path.removePrefix("$prefix$root/").takeIf { it != path } }
            ?.takeIf { it.endsWith(".kt") || it.endsWith(".java") }
    }

    private fun Mutant.detected(): Boolean = status == MutantStatus.KILLED || status == MutantStatus.TIMED_OUT

    private fun responsible(
        mutant: Mutant,
        changedTests: Set<String>,
        testFilesChanged: Boolean
    ): Boolean {
        val named = mutant.killingTests.ifEmpty { mutant.coveringTests }
        val classes = named.mapNotNull { testClass(it) }
        return if (classes.isEmpty() || classes.size < named.size) {
            testFilesChanged || changedTests.isNotEmpty()
        } else {
            classes.any(changedTests::contains)
        }
    }

    private fun allowed(
        name: String,
        include: List<String>,
        exclude: List<String>
    ): Boolean {
        val included = include.isEmpty() || include.any { classGlob(it).matches(name) }
        return included && exclude.none { classGlob(it).matches(name) }
    }

    companion object {
        private const val ADDED = 'A'
        private const val DELETED = 'D'
        private val MAIN_ROOTS = listOf("src/main/kotlin", "src/main/java")
        private val TEST_ROOTS = listOf("src/test/kotlin", "src/test/java")
        private val CLASS_SEGMENT = Regex("""\[class:([^\]]+)]""")

        /** The selection for the subproject [project] of the repository [root], from the class files of its build. */
        fun forProject(
            root: Path,
            project: String,
            ignored: List<String> = emptyList()
        ): PitTargets {
            val build = root.resolve(project).resolve("build/classes")
            return PitTargets(
                project,
                ClassIndex.read(listOf(build.resolve("kotlin/main"), build.resolve("java/main"))),
                ClassIndex.read(listOf(build.resolve("kotlin/test"), build.resolve("java/test"))),
                ignored.map(::Glob)
            )
        }

        /** The files of the worktree [root] that differ from the commit [since], or null when Git does not know it. */
        fun changes(
            root: Path,
            since: String
        ): List<Change>? {
            val known = Git.run(root, "rev-parse", "--verify", "-q", "$since^{commit}") != null
            val diff = if (known) Git.paths(root, "diff", "--name-status", "--no-renames", "-z", since, "--") else null
            val untracked = Git.paths(root, "ls-files", "-z", "--others", "--exclude-standard").orEmpty()
            return diff?.let { entries ->
                entries.chunked(2).filter { it.size == 2 }.map { (status, path) -> Change(status.first(), path) } +
                    untracked.map { Change(ADDED, it) }
            }
        }

        /** The top-level test class of the name of a test in a report of PIT, or null when it names none. */
        fun testClass(test: String): String? {
            val name =
                CLASS_SEGMENT.find(test)?.groupValues?.get(1)
                    ?: test.substringBefore(".[", "").ifEmpty { test.substringBeforeLast('.', "") }
            return name.substringBefore('$').ifEmpty { null }
        }

        private fun classGlob(glob: String): Regex =
            Regex(glob.split('*').joinToString(".*") { part -> part.split('?').joinToString(".") { Regex.escape(it) } })
    }
}
