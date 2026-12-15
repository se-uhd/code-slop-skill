package de.seuhd.codeslop.cli.hook

import de.seuhd.codeslop.cli.hook.FolderWords.Change
import de.seuhd.codeslop.cli.hook.FolderWords.Reach
import java.nio.file.Path

// ADR-016 whether a line holds a path that the guard protects, for GuardedPaths: the code-slop folder, the Git
// directory, or a Git configuration file. GuardedPaths asks about a write to an expansion only in such a line. A word
// holds such a path when words resolves it to one, or to a pattern that can reach the folder, or when guarded holds for
// its path. Otherwise the part of the word that the guard cannot place counts by the names of ProtectedPaths: the part
// after each expansion, or the whole word when it is relative in an unknown directory
internal class GuardedNames(
    private val words: FolderWords,
    private val guarded: (Path) -> Boolean
) {
    /** Whether a word of [commands], each in its directory from [places], holds a path that the guard protects. */
    fun named(
        commands: List<ShellLine.Command>,
        places: List<Path?>,
        plain: Change
    ): Boolean =
        commands.withIndex().any { (index, command) ->
            val here = places[index]
            buildList {
                addAll(command.words)
                addAll(command.targets)
                addAll(command.environment)
            }.any { names(it, here, plain) }
        }

    private fun names(
        word: String,
        here: Path?,
        plain: Change
    ): Boolean =
        words.reach(word, here, written = false, plain) != Reach.NONE ||
            FolderWords.paths(word).any { path ->
                words.resolve(here, path)?.let(guarded) == true ||
                    free(path, here).any(ProtectedPaths.NAMES::containsMatchIn)
            }

    private companion object {
        // ADR-016 the parts of a word that the guard cannot place
        private fun free(
            word: String,
            here: Path?
        ): List<String> =
            if (here == null && !Posts.anchored(word)) listOf(word) else word.split(ShellLine.MARK).drop(1)
    }
}
