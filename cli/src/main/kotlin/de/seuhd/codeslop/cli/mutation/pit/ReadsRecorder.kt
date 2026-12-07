package de.seuhd.codeslop.cli.mutation.pit

import de.seuhd.codeslop.cli.util.Git
import jdk.jfr.consumer.RecordingFile
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString

/**
 * What one JVM of the task `testReads` did, from its recording of JFR. [loaded] holds the binary names of the classes
 * that it loaded, [read] the paths of the files that it read, and [started] the commands of its processes.
 */
data class TestJvm(
    val loaded: Set<String>,
    val read: Set<String>,
    val started: List<String> = emptyList()
)

/**
 * Makes the record of the subproject [project] of the repository [root] with the classes [main] and [tests], for the
 * files of the [checkout] (ADR 020). The test class of a JVM is each loaded test class that no other one extends. A
 * relative path starts at the folder of [project], and a process reads the absolute paths of its command. A built
 * resource counts as its source in `src/main/resources` or `src/test/resources`, or else as each file of the checkout
 * with the same content and the same path below the resources.
 */
class ReadsRecorder(
    root: Path,
    project: String,
    private val main: ClassIndex,
    private val tests: ClassIndex,
    private val checkout: Set<String>
) {
    private val realRoot = root.toRealPath()
    private val workingDir = root.resolve(project)
    private val files = mutableMapOf<Path, List<String>>()

    /** The record of the JVMs [jvms]. */
    fun record(jvms: List<TestJvm>): TestReads {
        val reads = mutableListOf<Pair<String, String>>()
        val loads = mutableListOf<Pair<String, String>>()
        jvms.forEach { jvm ->
            val named = jvm.started.flatMap { it.split(ARGUMENT_BREAK) }.filter(::absolute)
            val process = if (jvm.started.isEmpty()) emptyList() else listOf(TestReads.PROCESS)
            val read = (jvm.read + named).flatMap(::file) + process
            val loaded =
                jvm.loaded
                    .map { it.substringBefore('$') }
                    .filter(main::hasTopLevel)
                    .toSet()
            testClasses(jvm.loaded).forEach { test ->
                read.mapTo(reads) { test to it }
                loaded.mapTo(loads) { test to it }
            }
        }
        return TestReads(reads, loads)
    }

    private fun testClasses(loaded: Set<String>): Set<String> {
        val classes = loaded.filter { tests.named(it)?.test == true }.map { it.substringBefore('$') }.toSet()
        return classes.filterNot { base -> subclassed(base, classes - base) }.toSet()
    }

    private fun subclassed(
        base: String,
        others: Set<String>
    ): Boolean = tests.subtypesOf(tests.within(base).mapTo(mutableSetOf()) { it.name }).any { it.topLevel in others }

    private fun absolute(argument: String): Boolean = runCatching { Path.of(argument).isAbsolute }.getOrDefault(false)

    private fun file(read: String): List<String> =
        runCatching { workingDir.resolve(read).normalize() }
            .getOrNull()
            ?.let { path -> files.getOrPut(path) { checkoutFiles(path) } }
            .orEmpty()

    private fun checkoutFiles(path: Path): List<String> {
        val real = runCatching { path.toRealPath() }.getOrDefault(path)
        val relative = realRoot.relativize(real).invariantSeparatorsPathString
        return when {
            !real.startsWith(realRoot) -> emptyList()
            relative in checkout -> listOf(relative)
            else -> sources(relative, real)
        }
    }

    private fun sources(
        relative: String,
        built: Path
    ): List<String> =
        BUILT_RESOURCE
            .matchEntire(relative)
            ?.takeIf { Files.isRegularFile(built) }
            ?.destructured
            ?.let { (dir, sourceSet, below) ->
                val source = "${if (dir.isEmpty()) "" else "$dir/"}src/$sourceSet/resources/$below"
                if (source in checkout) {
                    listOf(source)
                } else {
                    val bytes = Files.readAllBytes(built)
                    checkout.filter { (it == below || it.endsWith("/$below")) && same(it, bytes) }
                }
            }.orEmpty()

    private fun same(
        relative: String,
        bytes: ByteArray
    ): Boolean {
        val file = realRoot.resolve(relative)
        return Files.isRegularFile(file) && Files.readAllBytes(file).contentEquals(bytes)
    }

    companion object {
        private val BUILT_RESOURCE = Regex("""(?:(.+)/)?build/resources/(main|test)/(.+)""")
        private val ARGUMENT_BREAK = Regex("""[\s:=]+""")
        private const val CLASS_LOAD = "jdk.ClassLoad"
        private const val FILE_READ = "jdk.FileRead"
        private const val PROCESS_START = "jdk.ProcessStart"

        /** The files of the worktree [root] that Git tracks or would add, or null outside of Git. */
        fun checkout(root: Path): Set<String>? =
            Git.paths(root, "ls-files", "-z", "--cached", "--others", "--exclude-standard")?.toSet()

        /** The JVM of the recording of JFR [file]. */
        fun read(file: Path): TestJvm {
            val loaded = mutableSetOf<String>()
            val read = mutableSetOf<String>()
            val started = mutableListOf<String>()
            RecordingFile.readAllEvents(file).forEach { event ->
                when (event.eventType.name) {
                    CLASS_LOAD -> event.getClass("loadedClass")?.name?.let(loaded::add)
                    FILE_READ -> event.getString("path")?.let(read::add)
                    PROCESS_START -> started += event.getString("command").orEmpty()
                }
            }
            return TestJvm(loaded, read, started)
        }
    }
}
