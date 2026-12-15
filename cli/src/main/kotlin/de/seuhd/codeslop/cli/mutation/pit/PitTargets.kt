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
 * Selects the classes of the subproject [project] that PIT mutates after a change, from the report of the full run and
 * the compiled classes ([main], [tests]). It selects the classes of each changed main file and the classes in which a
 * changed or deleted test, or a subclass of it, killed a mutant. It also selects a class with an uncovered mutant when
 * a changed test names that class. A change outside the sources that [ignored] does not match requires a full run, and
 * so does a test file with a class that other tests can use (ADR 011).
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

        /** Run PIT over [classes], the classes of the group that the change can affect, or over none if it is empty. */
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
            val testClasses: List<String>,
            val added: Boolean
        ) : Effect
    }

    /**
     * Decides which classes PIT mutates for [changes] since the full run of [report], among the classes that pass
     * [include] and [exclude]. [unmutated] lists the classes of the group in which the full run did not create a
     * mutant.
     */
    fun decide(
        report: MutationReport?,
        changes: List<Change>?,
        include: List<String> = emptyList(),
        exclude: List<String> = emptyList(),
        unmutated: Set<String>? = null
    ): Decision {
        val effects = changes?.mapNotNull(::effect)
        val full = effects?.filterIsInstance<Effect.Full>()?.firstOrNull()
        val uncovered =
            if (report == null || changes == null || unmutated == null) {
                null
            } else {
                uncovered(report, changes, unmutated, include, exclude)
            }
        return when {
            report == null -> Decision.All("the report of a full run is missing or cannot be read")
            effects == null -> Decision.All("Git cannot resolve the commit of the full run")
            report.mutants.isEmpty() -> Decision.All("the report of the full run does not contain mutants")
            unmutated == null -> Decision.All("the list of the classes without mutants in the full run is missing")
            uncovered != null -> Decision.All("the full run neither reports a mutant in $uncovered nor lists it")
            full != null -> Decision.All(full.reason)
            else -> Decision.Classes(classes(report, effects, include, exclude).distinct().sorted())
        }
    }

    /** The top-level classes of the group without a mutant in [report], sorted by name. */
    fun unmutated(
        report: MutationReport,
        include: List<String> = emptyList(),
        exclude: List<String> = emptyList()
    ): List<String> {
        val mutated = report.mutants.flatMap(main::topLevelsOf).toSet()
        return main.topLevels.filter { allowed(it, include, exclude) && it !in mutated }.sorted()
    }

    private fun classes(
        report: MutationReport,
        effects: List<Effect>,
        include: List<String>,
        exclude: List<String>
    ): List<String> {
        val tested = effects.filterIsInstance<Effect.Tested>()
        val reported = report.tests.mapNotNull(::testClass).toSet()
        val gone = reported.filterNot(tests::hasTopLevel)
        val changedTests = withSubtypes(tested.flatMap { it.testClasses }.toSet() + gone)
        // ADR-011 a test class in a new file did not kill a mutant in the report, unless the report lists it after a
        // move
        val killingTestChanged = tested.any { !it.added } || changedTests.any { it in reported }
        val killedIn =
            report.mutants
                .filter { it.detected() && responsible(it, changedTests, killingTestChanged) }
                .flatMap(main::classesOf)
        val withoutTest =
            report.mutants
                .filter { it.status == MutantStatus.NO_COVERAGE }
                .flatMap(main::topLevelsOf)
                .toSet()
        val reached =
            changedTests
                .asSequence()
                .flatMap(tests::within)
                .flatMap { it.references }
                .map { it.substringBefore('$') }
                .filter { it in withoutTest }
                .flatMap { top ->
                    main
                        .sourceOf(top)
                        ?.let(main::ofSource)
                        .orEmpty()
                        .map { it.name }
                }.toList()
        val mutated = effects.filterIsInstance<Effect.Mutated>().flatMap { it.classes }
        return buildList {
            addAll(mutated)
            addAll(killedIn)
            addAll(reached)
        }.filter { allowed(it, include, exclude) }
    }

    private fun withSubtypes(classes: Set<String>): Set<String> {
        val nested = classes.flatMap(tests::within).map { it.name }
        return classes + tests.subtypesOf(classes + nested).map { it.topLevel }
    }

    private fun uncovered(
        report: MutationReport,
        changes: List<Change>,
        unmutated: Set<String>,
        include: List<String>,
        exclude: List<String>
    ): String? {
        val changed = changes.mapNotNull { source(it.path, MAIN_ROOTS) }.toSet()
        val covered = report.mutants.flatMap(main::topLevelsOf).toSet() + unmutated
        return main.topLevels.sorted().firstOrNull { top ->
            allowed(top, include, exclude) && top !in covered && main.sourceOf(top) !in changed
        }
    }

    private fun effect(change: Change): Effect? {
        val mainSource = source(change.path, MAIN_ROOTS)
        val testSource = source(change.path, TEST_ROOTS)
        return when {
            mainSource != null -> mainEffect(change, mainSource)
            testSource != null -> testEffect(change, testSource)
            ignored.any { it.matches(change.path) } -> null
            else -> Effect.Full("${change.path} changed, and no class shows what the change affects")
        }
    }

    private fun mainEffect(
        change: Change,
        source: String
    ): Effect? {
        val classes = main.ofSource(source).map { it.name }
        return when {
            change.status == DELETED -> null
            classes.isEmpty() -> Effect.Full("no class in $BUILD is compiled from ${change.path}")
            else -> Effect.Mutated(classes)
        }
    }

    private fun testEffect(
        change: Change,
        source: String
    ): Effect {
        val groups = tests.ofSource(source).groupBy { it.topLevel }
        val shared =
            groups.entries.firstOrNull { (_, classes) -> classes.none { it.test } && classes.any { it.shared } }
        return if (shared != null) {
            Effect.Full("${change.path} holds ${shared.key}, which other tests can use")
        } else {
            Effect.Tested(groups.keys.toList(), change.status == ADDED)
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

    private fun responsible(
        mutant: Mutant,
        changedTests: Set<String>,
        killingTestChanged: Boolean
    ): Boolean {
        val named = mutant.killingTests.ifEmpty { mutant.coveringTests }
        val classes = named.mapNotNull { testClass(it) }
        return if (classes.isEmpty() || classes.size < named.size) {
            killingTestChanged
        } else {
            classes.any(changedTests::contains)
        }
    }

    companion object {
        private const val ADDED = 'A'
        private const val DELETED = 'D'
        private val MAIN_ROOTS = listOf("src/main/kotlin", "src/main/java")
        private val MAIN_CLASSES = listOf("build/classes/kotlin/main", "build/classes/java/main", "target/classes")
        private val TEST_CLASSES = listOf("build/classes/kotlin/test", "build/classes/java/test", "target/test-classes")
        private val BUILD = "the build in ${MAIN_CLASSES.joinToString()}"
        private val TEST_ROOTS = listOf("src/test/kotlin", "src/test/java")
        private val CLASS_SEGMENT = Regex("""\[class:([^]]+)]""")

        /**
         * The selection for the subproject [project] of the repository [root], from its class files in the Gradle
         * directories below `build/classes` and the Maven directories below `target`.
         */
        fun forProject(
            root: Path,
            project: String,
            ignored: List<String> = emptyList()
        ): PitTargets {
            val dir = root.resolve(project)
            return PitTargets(
                project,
                mainClasses(root, project),
                ClassIndex.read(TEST_CLASSES.map(dir::resolve)),
                ignored.map(::Glob)
            )
        }

        /** The main classes of the subproject [project] in the repository [root], read from its class files. */
        fun mainClasses(
            root: Path,
            project: String
        ): ClassIndex = ClassIndex.read(MAIN_CLASSES.map(root.resolve(project)::resolve))

        /** The files in the worktree [root] that differ from the commit [since], or null if Git cannot resolve it. */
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

        /** Whether Git knows the commits [since] and [base], and [since] is [base] or one of its ancestors. */
        fun descends(
            root: Path,
            since: String,
            base: String
        ): Boolean {
            val commits =
                listOf(since, base).mapNotNull { commit ->
                    Git.run(root, "rev-parse", "--verify", "-q", "--end-of-options", "$commit^{commit}")
                }
            return commits.size == 2 && Git.run(root, "merge-base", "--is-ancestor", commits[0], commits[1]) != null
        }

        /** The top-level test class in the test name [test] of a PIT report, or null if the name has no class. */
        fun testClass(test: String): String? {
            val name =
                CLASS_SEGMENT.find(test)?.groupValues?.get(1)
                    ?: test.substringBefore(".[", "").ifEmpty { test.substringBeforeLast('.', "") }
            return name.substringBefore('$').ifEmpty { null }
        }
    }
}

private fun Mutant.detected(): Boolean = status == MutantStatus.KILLED || status == MutantStatus.TIMED_OUT

internal fun allowed(
    name: String,
    include: List<String>,
    exclude: List<String>
): Boolean {
    val included = include.isEmpty() || include.firstOrNull { classGlob(it).matches(name) } != null
    return included && exclude.firstOrNull { classGlob(it).matches(name) } == null
}

private fun classGlob(glob: String): Regex =
    Regex(glob.split('*').joinToString(".*") { part -> part.split('?').joinToString(".") { Regex.escape(it) } })
