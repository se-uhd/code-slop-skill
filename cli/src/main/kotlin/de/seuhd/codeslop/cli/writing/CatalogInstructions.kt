package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Path
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

/**
 * Applies the deterministic writing rules for the kind `instruction` to the prose fields of the catalogs in a
 * repository, the files `rules/<catalog>.toml`. `catalog --check` runs them when `[writing] kinds` names `instruction`.
 * A catalog has no exemption comment, so the only fix for a finding is to reword the text. The catalog check rejects
 * the avoided words by itself.
 */
class CatalogInstructions(
    config: Config,
    private val root: Path
) {
    private val checks = WritingChecks(config, root, vocabularyKinds = setOf(TextKind.INSTRUCTION))

    /** The violations in the catalogs that Git lists as tracked, or as untracked and not ignored. */
    fun violations(): List<Violation> =
        Git
            .paths(root, "ls-files", "-z", "--cached", "--others", "--exclude-standard")
            .orEmpty()
            .filter { Instructions.catalog(it) && checks.applies(TextKind.INSTRUCTION, it) }
            .filter { root.resolve(it).isRegularFile() }
            .sorted()
            .flatMap { checks.violations(Instructions.passages(it, root.resolve(it).readText())) }
}
