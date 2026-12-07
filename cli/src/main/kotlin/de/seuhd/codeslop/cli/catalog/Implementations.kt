package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.checks.Checks
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

/**
 * What the `checked-by` field of a deterministic rule outside the test catalog names. It names a check of the command
 * line, such as `check-comments`, or `detekt:<rule>`, a rule of the subproject `detekt`. `models:<name>` is a function
 * or a class of the subproject `models`, and `test:<path>` a test file of the repository. `profiles` is the tool of
 * each profile, and `diff` the check of the hooks that compares a change with HEAD (`Weakening`). `check-text` is the
 * check of the texts of a session, which the hooks of the texts run as well.
 *
 * @param root the root of a checkout of code-slop-skill, or null when only the checks of the command line are known
 */
class Implementations(
    private val root: Path?
) {
    private val declarations by lazy { declarations("detekt") to declarations("models") }

    /** Whether [entry] names something that exists. */
    fun exists(entry: String): Boolean =
        when {
            entry == PROFILES || entry == DIFF || entry == CHECK_TEXT || Checks.byName(entry) != null -> true
            entry.startsWith(DETEKT) -> entry.removePrefix(DETEKT) in declarations.first
            entry.startsWith(MODELS) -> entry.removePrefix(MODELS) in declarations.second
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
        const val CHECK_TEXT = "check-text"
        const val DETEKT = "detekt:"
        const val MODELS = "models:"
        const val TEST = "test:"
        private val DECLARATION =
            Regex("""^(?:[a-z]+ )*(?:fun(?: <[^>]+>)?|class|object) ([A-Za-z]\w*)""", RegexOption.MULTILINE)
    }
}
