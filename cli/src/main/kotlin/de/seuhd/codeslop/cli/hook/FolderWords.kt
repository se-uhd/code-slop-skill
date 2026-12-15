package de.seuhd.codeslop.cli.hook

import java.nio.file.Files
import java.nio.file.Path

// ADR-016 what a word of a command reaches of the code-slop folder, for GuardedPaths. A literal path below the folder
// reaches it, and a pattern or an expansion may. git is the real path of the common Git directory, home is the
// directory of ~, and guarded holds for the other paths that the guard protects, for a word in an unknown directory
internal class FolderWords(
    private val git: Path,
    private val home: String,
    private val guarded: (Path) -> Boolean = { false }
) {
    /** How far a word reaches: not the folder, maybe the folder, or a path inside the folder. */
    enum class Reach { NONE, MAYBE, INSIDE }

    /**
     * What a command does with its words: the checks skip them for a reader, git, or the CLI ([operandsExempt]), it
     * writes, replaces, or removes them ([changesOperands]), it [deletes] directories, or it writes through `find`
     * ([findWrites]). The other flags are true when the line prints the Git directory ([gitDirectoryPrinted]) or the
     * folder ([folderPrinted]), or when it holds a path that the guard protects ([pathNamed]).
     */
    data class Change(
        val operandsExempt: Boolean,
        val changesOperands: Boolean,
        val deletes: Boolean,
        val findWrites: Boolean,
        val gitDirectoryPrinted: Boolean,
        val folderPrinted: Boolean,
        val pathNamed: Boolean
    ) {
        companion object {
            /** The change with every flag false. */
            val NONE =
                Change(
                    operandsExempt = false,
                    changesOperands = false,
                    deletes = false,
                    findWrites = false,
                    gitDirectoryPrinted = false,
                    folderPrinted = false,
                    pathNamed = false
                )
        }
    }

    private class Pattern(
        val base: Path?,
        val first: String,
        val open: Boolean
    )

    /** The code-slop folder of the common Git directory, as [Session.stateDir] gives it. */
    val folder: Path = Session.stateDir(git)

    /** What [word] reaches from [here] (null when unknown). The command writes [word] when [written] is true. */
    fun reach(
        word: String,
        here: Path?,
        written: Boolean,
        change: Change
    ): Reach =
        if (word.startsWith("-") && !written) {
            option(word, here, change)
        } else {
            val assigned = assignedValue(word)?.let { reach(it, here, written, change) }
            maxOf(assigned ?: Reach.NONE, path(word, here, written, change))
        }

    // ADR-016 an expansion in a word that the command writes, replaces, or removes may reach any path when the line
    // holds a path that the guard protects
    private fun path(
        word: String,
        here: Path?,
        written: Boolean,
        change: Change
    ): Reach {
        val writer = written || !change.operandsExempt
        val anywhere = ShellLine.MARK in word && change.pathNamed && (written || change.changesOperands)
        return printed(word, change) ?: located(word, here, writer, anywhere, change)
    }

    // ADR-016 a literal path below the folder reaches it, and so does a path above it that the command deletes. A
    // pattern or an expansion may reach it by the rule of toward()
    private fun located(
        word: String,
        here: Path?,
        writer: Boolean,
        anywhere: Boolean,
        change: Change
    ): Reach {
        val pattern = pattern(word, here)
        val base = pattern.base
        return when {
            base == null -> if (anywhere) Reach.MAYBE else Reach.NONE

            base.startsWith(folder) -> Reach.INSIDE

            pattern.open -> open(pattern, base, anywhere)

            change.deletes && folder.startsWith(base) -> Reach.INSIDE

            // ADR-016 the Git directory as an operand of a writer, as in cp -r d/code-slop .git/ or tar -C .git
            writer && base.startsWith(git) && folder.startsWith(base) -> Reach.MAYBE

            else -> Reach.NONE
        }
    }

    // ADR-016 the value of an option such as --output=<path> or -o<path> is a path that the command may write
    private fun option(
        word: String,
        here: Path?,
        change: Change
    ): Reach = optionValue(word)?.let { reach(it, here, false, change) } ?: Reach.NONE

    private fun open(
        pattern: Pattern,
        base: Path,
        anywhere: Boolean
    ): Reach = if (anywhere || toward(pattern, base)) Reach.MAYBE else Reach.NONE

    // ADR-016 whether a pattern whose fixed part is base, the folder or a directory above it, may reach the folder:
    // when its first open part can match the next name on the path to the folder, or when that part has an expansion
    // and base is the Git directory. Above the Git directory, an expansion counts only through anywhere
    private fun toward(
        pattern: Pattern,
        base: Path
    ): Boolean {
        if (!folder.startsWith(base)) return false
        val first = pattern.first
        val next = folder.getName(base.nameCount).toString()
        val hidden = next.startsWith(".") && !first.startsWith(".")
        val matches = ShellLine.MARK !in first && ShellPatterns.glob(first).matches(next) && !hidden
        return matches || (ShellLine.MARK in first && base.startsWith(git))
    }

    /** Whether [word] from [here] names the folder or a directory above it. */
    fun ancestor(
        word: String,
        here: Path?
    ): Boolean = resolve(here, word)?.let { folder.startsWith(it) } == true

    /**
     * Whether the directory [word] from [here] may be the folder: when it contains code-slop, or when it is a pattern
     * or an expansion that may reach the folder.
     */
    fun reachesFolder(
        word: String,
        here: Path?
    ): Boolean {
        val pattern = pattern(word, here)
        val base = pattern.base?.takeIf { pattern.open }
        return Session.FOLDER in word || (base != null && toward(pattern, base))
    }

    /**
     * The canonical path of [word] from [here]. In an unknown directory, a relative word stands for the path that the
     * guard protects in the Git directory that it ends in, as `../.git/config` stands for `config` there, or for none.
     */
    fun resolve(
        here: Path?,
        word: String
    ): Path? {
        val base = if (Posts.anchored(word)) Path.of("/") else here
        if (base == null) return below(git, word).map(::canonical).firstOrNull { it.startsWith(folder) || guarded(it) }
        return Posts.resolve(base, word.ifEmpty { "." }, home)?.let(::canonical)
    }

    // ADR-016 a word split at its first glob character or expansion: the directory of its fixed part, and its first
    // open part
    private fun pattern(
        word: String,
        here: Path?
    ): Pattern {
        val open = word.indexOfFirst { it in OPEN }
        if (open < 0) return Pattern(resolve(here, word), "", open = false)
        val fixed = word.take(open)
        val first = word.drop(fixed.lastIndexOf('/') + 1).substringBefore('/')
        return Pattern(resolve(here, fixed.substringBeforeLast('/', "")), first, open = true)
    }

    companion object {
        /**
         * The real path of the deepest existing directory of [path], followed by the rest of [path], so that a link,
         * such as /var for /private/var, does not hide the folder.
         */
        fun canonical(path: Path): Path {
            var existing = path.toAbsolutePath().normalize()
            var rest = Path.of("")
            while (existing.parent != null && !Files.exists(existing)) {
                rest = existing.fileName.resolve(rest)
                existing = existing.parent
            }
            val real = runCatching { existing.toRealPath() }.getOrDefault(existing)
            return real.resolve(rest).normalize()
        }

        /** The value of an option [word] such as `--output=<path>` or `-o<path>`, or null for none. */
        fun optionValue(word: String): String? {
            val value = if (word.startsWith("--")) word.substringAfter('=', "") else word.drop(2)
            return value.takeIf { word.startsWith("-") && value.isNotEmpty() && !value.startsWith("-") }
        }

        /** The value of an assignment [word] such as `of=<path>` of `dd`, or null for none. */
        fun assignedValue(word: String): String? = ASSIGNED.find(word)?.let { word.substring(it.range.last + 1) }

        /** The paths that [word] may name: the word, and the value of an option or of an assignment in it. */
        fun paths(word: String): List<String> = listOfNotNull(word, optionValue(word), assignedValue(word))

        // ADR-016 the paths in the Git directory git that a relative word without an expansion ends in, as
        // ../.git/config ends in config of git. Each name of git in the word, in any letter case, gives one
        private fun below(
            git: Path,
            word: String
        ): List<Path> {
            val path = runCatching { Path.of(word).normalize() }.getOrNull()
            if (path == null || path.isAbsolute || ShellLine.MARK in word) return emptyList()
            val name = git.fileName?.toString()
            return (0 until path.nameCount).filter { path.getName(it).toString().equals(name, ignoreCase = true) }.map {
                if (it + 1 < path.nameCount) git.resolve(path.subpath(it + 1, path.nameCount)) else git
            }
        }

        // ADR-016 a word after the output of git rev-parse --git-path code-slop, which is inside the folder when the
        // line also prints the Git directory. Also a word that starts with an expansion in a line that prints the
        // folder
        private fun printed(
            word: String,
            change: Change
        ): Reach? =
            when {
                ShellLine.MARK in word && TAIL.containsMatchIn(word.substringAfterLast(ShellLine.MARK)) -> {
                    if (change.gitDirectoryPrinted) Reach.INSIDE else Reach.MAYBE
                }

                change.folderPrinted && word.startsWith(ShellLine.MARK) -> {
                    Reach.INSIDE
                }

                else -> {
                    null
                }
            }

        private const val OPEN = ShellPatterns.GLOB + ShellLine.MARK
        private val TAIL = Regex("^/" + Regex.escape(Session.FOLDER) + "(/|$)")
        private val ASSIGNED = Regex("""^[A-Za-z_][A-Za-z0-9_]*=""")
    }
}
