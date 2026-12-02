package de.seuhd.codeslop.cli.glossary

import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.check.AvoidedWords
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.Glob
import de.seuhd.codeslop.cli.util.RepositoryPaths
import de.seuhd.codeslop.cli.vendor.Layout
import java.nio.file.Path
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

/**
 * The subcommand `glossary`, which reads the text of a repository for its glossary. Without `--check`, it lists the
 * terms of the glossary and the compounds of the identifiers that the prose uses, as a table for the skill that writes
 * the glossary. With `--check`, it checks the repository against the glossary with [GlossaryCheck]. The glossary is
 * `--glossary`, `[vocabulary] glossary`, or `GLOSSARY.md`, and `[glossary] exclude` and `--exclude` keep records and
 * data out, as the scope paragraph of the glossary names them.
 */
class GlossaryCommand(
    private val root: Path,
    private val config: Config
) {
    /** The result of a check, or the table of the terms as notes. */
    fun run(
        check: Boolean,
        glossaryPath: String?,
        exclude: List<String>,
        minUses: Int
    ): CheckResult {
        val path = path(glossaryPath)
        val file = RepositoryPaths.resolve(root, path, "the glossary")
        if (check && !file.isRegularFile()) {
            return CheckResult(
                failures = listOf("$path does not exist. Run code-slop glossary to list the terms, and write it.")
            )
        }
        val glossary = Glossary(path, if (file.isRegularFile()) file.readText() else "")
        val terms =
            read(
                buildList {
                    addAll(exclude)
                    addAll(config.strings("glossary.exclude").orEmpty())
                    add(path)
                }
            )
        val scope = Regex(config.string("vocabulary.glossary-scope") ?: AvoidedWords.GLOSSARY_SCOPE)
        val glossaryCheck = GlossaryCheck(glossary, terms, scope, minUses)
        return if (check) {
            glossaryCheck.check()
        } else {
            CheckResult(notes = listOf(HEADER) + glossaryCheck.terms().map { it.toString() })
        }
    }

    /** The tables of the glossary that [Glossary] does not read, each with its line and header. */
    fun skipped(glossaryPath: String?): List<String> {
        val path = path(glossaryPath)
        val file = RepositoryPaths.resolve(root, path, "the glossary")
        return if (file.isRegularFile()) Glossary(path, file.readText()).skipped.map { it.toString() } else emptyList()
    }

    private fun path(glossaryPath: String?): String = glossaryPath ?: config.string("vocabulary.glossary") ?: DEFAULT

    private fun read(exclude: List<String>): Terms {
        val globs = exclude.map(::Glob)
        val layout = Layout(config.table("vendor"), Resources.bundled(), "")
        val terms = Terms(config)
        Git
            .paths(root, "ls-files", "-z", "--cached", "--others", "--exclude-standard")
            .orEmpty()
            .filter { path ->
                globs.none { it.matches(path) } && !layout.manages(path) &&
                    Languages.of(root, path)?.generated?.none { Glob(it).matches(path) } != false
            }.sorted()
            .forEach { path ->
                val file = root.resolve(path)
                if (file.isRegularFile()) terms.add(path, file.readText())
            }
        return terms
    }

    private companion object {
        const val DEFAULT = "GLOSSARY.md"
        const val HEADER = "term\tuses in prose\tidentifiers\tfiles\tglossary\tfirst use"
    }
}
