package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.checks.Checks
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

/**
 * The entries of the `checked-by` field of a deterministic rule outside the test rule set. An entry is a command, such
 * as `check-comments`, `detekt:<rule>` for a rule in the subproject `detekt`, or `test:<path>` for a test file.
 * `profiles` stands for the tool of each profile, and `diff` for the hook check that compares a change with its base
 * (`Weakening`).
 *
 * @param root the root of a checkout of code-slop-skill, or null when only the checks of the command line are known
 */
class Implementations(
    private val root: Path?
) {
    private val detektRules by lazy { declarations("detekt") }

    /** Whether [entry] names something that exists. */
    fun exists(entry: String): Boolean =
        when {
            entry == PROFILES || entry == DIFF || Checks.all.any { it.name == entry } -> true
            entry.startsWith(DETEKT) -> entry.removePrefix(DETEKT) in detektRules
            entry.startsWith(TEST) -> root?.resolve(entry.removePrefix(TEST))?.isRegularFile() == true
            else -> false
        }

    private fun declarations(subproject: String): Set<String> =
        root
            ?.resolve("$subproject/src/main/kotlin")
            ?.takeIf { Files.isDirectory(it) }
            ?.let { sources ->
                Files.walk(sources).use { files ->
                    files
                        .filter { it.isRegularFile() && it.extension == "kt" }
                        .toList()
                        .flatMap { file -> DECLARATION.findAll(file.readText()).map { it.groupValues[1] }.toList() }
                        .toSet()
                }
            }.orEmpty()

    private companion object {
        const val PROFILES = "profiles"
        const val DIFF = "diff"
        const val DETEKT = "detekt:"
        const val TEST = "test:"
        private val DECLARATION =
            Regex("""^(?:[a-z]+ )*(?:fun(?: <[^>]+>)?|class|object) ([A-Za-z]\w*)""", RegexOption.MULTILINE)
    }
}
