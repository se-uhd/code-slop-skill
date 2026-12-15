package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.hook.FolderWords.Reach
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.FileVisitor
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

// ADR-016 a find that writes and starts at an ancestor of the code-slop folder, for GuardedPaths. Without a test of the
// name, it changes what it finds below the folder, and with one, it may when a test can match a name on the way to the
// folder or in it. git is the real path of the common Git directory, words resolves a word to its canonical path, and
// walk visits each entry of a directory, as Files.walkFileTree does
internal class FolderFinds(
    private val git: Path,
    private val words: FolderWords,
    private val walk: (Path, FileVisitor<Path>) -> Unit = { start, visitor -> Files.walkFileTree(start, visitor) }
) {
    /** How far a find with the [operands] in [here] reaches into the folder, where [writes] is true when it writes. */
    fun reach(
        operands: List<String>,
        here: Path?,
        writes: Boolean
    ): Reach {
        val starts =
            operands
                .takeWhile { !it.startsWith("-") && it != "(" && it != "!" }
                .filter { it.isNotEmpty() }
                .ifEmpty { listOf(".") }
        val resolved = if (writes) starts.mapNotNull { words.resolve(here, it) } else emptyList()
        val above = resolved.filter { words.folder.startsWith(it) }
        val tests = operands.zipWithNext().filter { (option, _) -> option in NAME_TESTS + PATH_TESTS }
        val names = tests.filter { it.first in NAME_TESTS }.map { ShellPatterns.glob(it.second.lowercase()) }
        val logic = operands.any { it in LOGIC } || tests.any { it.first in PATH_TESTS }
        // ADR-016 a walk that fails may hide a name that a test matches, so the find goes to the user
        val found by lazy { names(above)?.map { it.lowercase() } }
        return when {
            above.isEmpty() -> Reach.NONE
            tests.isEmpty() -> if (above.any { it.startsWith(git) }) Reach.INSIDE else Reach.MAYBE
            logic || names.any { test -> found?.any { test.matches(it) } ?: true } -> Reach.MAYBE
            else -> Reach.NONE
        }
    }

    // ADR-016 the names on the way from each start to the folder and below it, as find would test them, or null when
    // the walk below the folder fails
    private fun names(starts: List<Path>): List<String>? {
        val folder = words.folder
        val below = linkedSetOf(folder)
        val walked = runCatching { walk(folder, Entries(below)) }.isSuccess
        val way = generateSequence(folder) { it.parent }.takeWhile { path -> starts.none { it == path } }.toList()
        return if (walked) (below + way).mapNotNull { it.fileName?.toString() } else null
    }

    // ADR-016 collects the entries of a walk into paths. An entry that vanishes during the walk, as a session file
    // that the hook of another session replaces, changes no other name, so the walk goes on past it. Any other failure
    // ends the walk
    private class Entries(
        private val paths: MutableSet<Path>
    ) : SimpleFileVisitor<Path>() {
        override fun preVisitDirectory(
            dir: Path,
            attrs: BasicFileAttributes
        ): FileVisitResult = FileVisitResult.CONTINUE.also { paths.add(dir) }

        override fun visitFile(
            file: Path,
            attrs: BasicFileAttributes
        ): FileVisitResult = FileVisitResult.CONTINUE.also { paths.add(file) }

        override fun visitFileFailed(
            file: Path,
            exc: IOException
        ): FileVisitResult = if (exc is NoSuchFileException) FileVisitResult.CONTINUE else throw exc

        override fun postVisitDirectory(
            dir: Path,
            exc: IOException?
        ): FileVisitResult = if (exc == null || exc is NoSuchFileException) FileVisitResult.CONTINUE else throw exc
    }

    private companion object {
        private val NAME_TESTS = setOf("-name", "-iname")
        private val PATH_TESTS = setOf("-path", "-ipath", "-wholename", "-iwholename", "-regex", "-iregex")
        private val LOGIC = setOf("!", "-not", "-o", "-or")
    }
}
