package de.seuhd.codeslop.cli.vendor

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.util.RepositoryPaths
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path

/**
 * The manifest of a vendored copy, such as `.claude/code-slop/vendor.tsv`: the version of code-slop that wrote it and
 * the SHA-256 of each copy by its path. [problems] holds each line that `vendor` does not act on, such as a path that
 * leads out of the root or a file that `vendor` does not manage.
 */
internal class Manifest(
    val exists: Boolean,
    val version: String?,
    val hashes: Map<String, String>,
    val problems: List<Violation>,
    /** The languages of the profiles and the mutation tools, or null in a manifest of an earlier version. */
    val languages: List<String>? = null
) {
    companion object {
        private val HEADER = Regex("""^# Files that code-slop (\S+) copied """)
        private val HASH = Regex("[0-9a-f]{64}")
        private const val LANGUAGES = "# Languages: "
        private const val RESTORE = "Restore the manifest that code-slop vendor wrote."

        /** The text of a manifest of [version] with the profiles and tools of [languages] and [hashes] by path. */
        fun render(
            version: String,
            languages: List<String>,
            hashes: Map<String, String>
        ): String =
            (
                listOf(
                    "# Files that code-slop $version copied (code-slop vendor). Do not edit them: code-slop vendor " +
                        "--check fails.",
                    LANGUAGES + languages.sorted().joinToString(", ")
                ) + hashes.map { (path, hash) -> "$hash\t$path" }
            ).joinToString("\n", postfix = "\n")

        /** Reads the manifest at [path] below [root], where a line may name only a path that [manages] accepts. */
        fun read(
            root: Path,
            path: String,
            manages: (String) -> Boolean
        ): Manifest {
            val link = RepositoryPaths.link(root, path)
            val file = root.resolve(path)
            return when {
                link != null -> Manifest(true, null, emptyMap(), listOf(linked(link)))
                !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) -> Manifest(false, null, emptyMap(), emptyList())
                else -> parse(path, String(Files.readAllBytes(file), Charsets.UTF_8), manages)
            }
        }

        /** The violation of a symbolic link at [path], which `vendor` neither reads nor writes through. */
        fun linked(path: String): Violation =
            Violation(
                path,
                null,
                "is a symbolic link. code-slop vendor reads and writes only regular files and directories below the " +
                    "root."
            )

        private fun parse(
            path: String,
            text: String,
            manages: (String) -> Boolean
        ): Manifest {
            var version: String? = null
            var languages: List<String>? = null
            val hashes = linkedMapOf<String, String>()
            val problems = mutableListOf<Violation>()
            for ((index, line) in text.lines().withIndex().filter { it.value.isNotBlank() }) {
                val fields = line.split('\t')
                val problem = if (line.startsWith("#")) null else problem(fields, hashes, manages)
                when {
                    line.startsWith(LANGUAGES) -> {
                        languages =
                            line.removePrefix(LANGUAGES).split(", ").filter { it.isNotBlank() }
                    }

                    line.startsWith("#") -> {
                        version = version ?: HEADER.find(line)?.groupValues?.get(1)
                    }

                    problem == null -> {
                        hashes[fields[1]] = fields[0]
                    }

                    else -> {
                        problems += Violation(path, index + 1, problem)
                    }
                }
            }
            return Manifest(true, version, hashes, problems, languages)
        }

        private fun problem(
            fields: List<String>,
            hashes: Map<String, String>,
            manages: (String) -> Boolean
        ): String? {
            val path = fields.getOrNull(1).orEmpty()
            val invalid = RepositoryPaths.problem(path)
            return when {
                fields.size != 2 ||
                    !HASH.matches(
                        fields[0]
                    )
                -> "is not a SHA-256 and a path separated by a tab. $RESTORE"

                invalid != null -> "names the path \"$path\", which $invalid. $RESTORE"

                path in hashes -> "names $path a second time. $RESTORE"

                !manages(path) -> "names $path, which code-slop vendor does not write. $RESTORE"

                else -> null
            }
        }
    }
}
