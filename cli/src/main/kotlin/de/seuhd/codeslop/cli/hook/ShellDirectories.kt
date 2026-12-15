package de.seuhd.codeslop.cli.hook

import java.nio.file.Files
import java.nio.file.Path

/**
 * Tracks the working directory of each command in a shell line from [start] through `cd`, `pushd`, `popd`, and `cd -`.
 * A list of directory changes runs as in bash, by the targets that are directories before the line ([isDirectory]),
 * and the commands that `&&` joins after a change run in its target. A change in a subshell ends with the subshell.
 * The directory is unknown (null) after a target from an expansion or a pattern, after a relative target while CDPATH
 * is set ([cdpath]), and after a list that can end in different directories. [home] is the directory of `~`.
 */
class ShellDirectories(
    start: Path?,
    private val cdpath: Boolean = false,
    private val home: String = Posts.home(),
    private val isDirectory: (Path) -> Boolean = { Files.isDirectory(it) }
) {
    /** A directory change of the line: its [target] word and the [directory] in which it runs, or null when unknown. */
    data class Move(
        val directory: Path?,
        val target: String
    )

    // ADR-016 the and-or list at one level of subshells, which starts in snapshot. A command that && joins next runs in
    // current, one that || joins in the outcome of the list so far, and one in a pipeline where the command before it
    // runs (last). The list has a head while it holds only directory changes outside a pipeline. There, settled is the
    // directory that bash leaves by the targets that are directories, and status tells whether the last change
    // succeeded, or null when its target is unknown. A change behind another command or at the end of a pipeline makes
    // the list uncertain. moves holds the changes since the directory was last known
    private class Level(
        val snapshot: Path?,
        var moves: List<Move>
    ) {
        private var current = snapshot
        private var settled = snapshot
        private var last = snapshot
        private var uncertain = false
        var head = true
            private set
        var status: Boolean? = true
        var operator: String? = null

        // ADR-016 the directory that every way of running the list so far leaves, or null when they differ
        fun outcome(): Path? = if (!uncertain || current == settled) settled else null

        fun next(): Path? =
            when (operator) {
                "||" -> outcome()
                "|", "|&" -> last
                else -> current
            }

        // ADR-016 a command runs in here, where a command after a pipe runs too. A command other than a directory
        // change outside a pipeline ends the head of the list, and a command that && joins after it runs in here
        fun ran(
            here: Path?,
            change: Boolean
        ) {
            last = here
            if (!change) {
                head = false
                current = here
            }
        }

        // ADR-016 a change at the head of the list to target, which bash leaves as the directory when settles holds
        fun changed(
            target: Path?,
            settles: Boolean
        ) {
            current = target
            if (settles) settled = target
        }

        // ADR-016 a change behind another command may run or not, which makes the list uncertain
        fun guessed(target: Path?) {
            uncertain = true
            current = target
        }
    }

    private var level = Level(start, emptyList())
    private val outer = ArrayDeque<Level>()
    private var previous: Path? = null
    private val stack = ArrayDeque<Path?>()

    // ADR-016 the directory of the next command inside the given number of subshells, or null when it is unknown. A
    // subshell starts where the next command of the list around it runs, and its changes end with it
    internal fun at(subshells: Int): Path? {
        val depth = subshells.coerceAtLeast(0)
        while (outer.size < depth) {
            outer.addLast(level)
            level = Level(level.next(), level.moves)
        }
        while (outer.size > depth) level = outer.removeLast()
        return level.next()
    }

    // ADR-016 the directory changes behind the unknown directory of the next command, or none when it is known
    internal val lost: List<Move> get() = if (level.next() == null) level.moves else emptyList()

    // ADR-016 follows a command of the parser, its words after the leading keywords, inside the given number of
    // subshells, which the operator ends. Without words, the operator follows a subshell, and ( opens one, which counts
    // as a command of the list
    internal fun step(
        subshells: Int,
        words: List<String>?,
        operator: String?
    ) {
        at(subshells)
        if (words != null || operator == "(") command(words.orEmpty(), operator)
        when (operator) {
            "&&", "||", "|", "|&" -> level.operator = operator
            "(" -> level.operator = null
            else -> end(operator == "&")
        }
    }

    // ADR-016 a change before a pipe runs in a subshell, and pushd -n and popd -n change only the stack
    private fun command(
        words: List<String>,
        operator: String?
    ) {
        val here = level.next()
        val name = words.firstOrNull()
        val word = words.drop(1).firstOrNull { !it.startsWith("-") || it == "-" }
        val stacked = name != "cd" && "-n" in words
        if (stacked && name == "pushd") stack.addLast(word?.let { change(here, it) })
        if (stacked && name == "popd") stack.removeLastOrNull()
        val piped = operator == "|" || operator == "|&"
        val change = name in MOVES && !stacked && !piped
        level.ran(here, change)
        if (change) {
            word?.takeIf { it != "-" }?.let { level.moves += Move(here, it) }
            val target = target(name, word, here)
            if (level.head) head(name, target, here) else uncertain(name, target, here)
        }
    }

    // ADR-016 a change at the head of the list runs as in bash: after &&, only when the change before it succeeded, and
    // after ||, only when it failed. A command that && joins after it runs in its target, also after a target that is
    // not a directory, since the command runs only when the change succeeds
    private fun head(
        name: String?,
        target: Path?,
        here: Path?
    ) {
        val runs =
            when (level.operator) {
                "&&" -> level.status
                "||" -> level.status?.not()
                else -> true
            }
        val exists = target?.let(isDirectory)
        if (runs != false) level.changed(target, settles = runs == true && exists != false)
        if (runs == true) level.status = exists
        if (runs == null || (runs && exists != false)) moved(name, here)
    }

    // ADR-016 a change behind another command, which includes one at the end of a pipeline, may run or not. A command
    // that && joins after it runs in its target. After ||, the change runs only when the command before it fails, so
    // the directory is unknown unless the change keeps it
    private fun uncertain(
        name: String?,
        target: Path?,
        here: Path?
    ) {
        level.guessed(if (level.operator == "||" && target != here) null else target)
        moved(name, here)
    }

    // ADR-016 a change that runs sets the directory of cd - and the stack of pushd and popd
    private fun moved(
        name: String?,
        here: Path?
    ) {
        previous = here
        if (name == "pushd") stack.addLast(here)
        if (name == "popd") stack.removeLastOrNull()
    }

    // ADR-016 the directory after a list is the one that every way of running it leaves. A list in the background
    // leaves the directory unknown unless it leads back to the directory before it
    private fun end(background: Boolean) {
        val outcome = level.outcome().takeIf { !background || it == level.snapshot }
        level = Level(outcome, if (outcome == null) level.moves else emptyList())
    }

    // ADR-016 the target of a change: the top of the stack for popd, the directory before the last change for cd -,
    // and ~ for cd without an operand. pushd without an operand swaps the top of the stack, which the tracker does not
    // follow
    private fun target(
        name: String?,
        word: String?,
        here: Path?
    ): Path? =
        when {
            name == "popd" -> stack.lastOrNull()
            word == "-" -> previous
            word == null -> if (name == "cd") change(here, "~") else null
            else -> change(here, word)
        }

    // ADR-016 with CDPATH set, cd first looks up a path that does not start with /, ., or ~ in the CDPATH folders
    private fun change(
        here: Path?,
        path: String
    ): Path? = if (cdpath && path.take(1) !in ROOTED) null else here?.let { resolve(it, path, home) }

    companion object {
        private val STACK = Regex("""[+-][0-9]+""")

        // ADR-016 the builtins that change the directory, the one set of them for the parser and the guard
        internal val MOVES = setOf("cd", "pushd", "popd")
        private val ROOTED = setOf("/", ".", "~")

        /**
         * Resolves [path] against [directory], with [home] for `~`, or returns null for an expansion, a pattern, or a
         * stack entry. A brace list counts as written.
         */
        fun resolve(
            directory: Path,
            path: String,
            home: String = Posts.home()
        ): Path? =
            path
                .takeUnless { ShellLine.MARK in it || STACK.matches(it) || it.any { c -> c in ShellPatterns.GLOB } }
                ?.let { Posts.resolve(directory, it, home) }
    }
}
