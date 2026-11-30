package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.Git
import java.nio.file.Path
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

/**
 * The deterministic writing rules of the kind `instruction` in the prose fields of the catalogs of a repository, the
 * files `rules/<catalog>.toml`, which `catalog --check` applies when `[writing] kinds` names `instruction`. A catalog
 * has no exemption comment, so the fix of a finding is a new wording. The check of the catalogs refuses the avoided
 * words on its own.
 */
class CatalogInstructions(
    config: Config,
    private val root: Path
) {
    private val checks = WritingChecks(config, root, vocabularyKinds = setOf(TextKind.INSTRUCTION))

    /** The violations in the catalogs that Git lists in the repository, tracked or untracked, outside the ignored. */
    fun violations(): List<Violation> =
        Git
            .paths(root, "ls-files", "-z", "--cached", "--others", "--exclude-standard")
            .orEmpty()
            .filter { Instructions.catalog(it) && checks.applies(TextKind.INSTRUCTION, it) }
            .filter { root.resolve(it).isRegularFile() }
            .sorted()
            .flatMap { checks.violations(Instructions.passages(it, root.resolve(it).readText())) }
}
