package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.checks.markdown.Versions
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.GitHooksPath
import de.seuhd.codeslop.cli.util.BuildVersion
import de.seuhd.codeslop.cli.vendored.VendoredCopy

/**
 * Decides whether a change of the tree is exempt from review (ADR 009). Each changed file must be a binary file, a
 * vendored copy with the text of this version, a code-slop pin of the mise configuration or of
 * `gradle/verification-metadata.xml` that changes only the version and the checksum, or a path in `[review] exempt`
 * whose changed lines match its pattern. The configuration and a Git hook are never exempt. The [configs] come from the
 * remote commits, and the stricter value of each key applies: every hook directory counts, and only the copies and the
 * directories of the copy that every configuration vendors.
 */
class ExemptChanges(
    private val trees: Trees,
    private val configs: List<Config>,
    private val review: ReviewConfig = configs.map { ReviewConfig(it) }.reduce(ReviewConfig::stricter),
    /**
     * The files that `install-vendored-copy` writes, or null when it refuses a configuration, so that no change counts
     * as a copy.
     */
    vendoredFiles: () -> Map<String, String>? = {
        copies(trees, configs)
            ?.map { it.files() }
            ?.reduce { kept, other -> kept.filter { [path, text] -> other[path] == text } }
    }
) {
    private val files by lazy(vendoredFiles)
    private val copies by lazy { copies(trees, configs).orEmpty() }
    private val directories by lazy {
        copies.map { it.directories.toSet() }.reduceOrNull(Set<String>::intersect).orEmpty()
    }
    private val hooks = configs.map { GitHooksPath.of(it).trimEnd('/') }.toSet()

    /**
     * The changed lines per file from the commit or tree [from] to [to], without the files with an exempt change. A
     * binary file that is not exempt, such as a Git hook, has 0 lines.
     */
    fun reviewed(
        from: String,
        to: String
    ): Map<String, Int> =
        trees.diffs
            .changes(from, to)
            .orEmpty()
            .filter { [path, lines] -> !exempt(from, to, path, lines == null) }
            .mapValues { [_, lines] -> lines ?: 0 }

    /** Whether each change from the commit [from] to the commit [to] is exempt, and false when Git fails. */
    fun exempt(
        from: String,
        to: String
    ): Boolean = trees.diffs.changes(from, to)?.all { [path, lines] -> exempt(from, to, path, lines == null) } == true

    private fun exempt(
        from: String,
        to: String,
        path: String,
        binary: Boolean
    ): Boolean =
        when {
            path in Config.FILE_NAMES || hooks.any { path.startsWith("$it/") } -> {
                false
            }

            binary -> {
                true
            }

            isVendored(from, path) -> {
                trees.diffs.blob(to, path) == files?.get(path)?.let(trees.diffs::hash)
            }

            path in MISE_CONFIGS -> {
                lines(from, to, path) { removed, added -> pin(removed, added) }
            }

            path == VERIFICATION -> {
                verification(from, to)
            }

            else -> {
                listed(from, to, path)
            }
        }

    // ADR-009 a path that install-vendored-copy writes, or a path below a directory of the copy in the commit [from]
    // with the wrapper script of an earlier copy, because only then install-vendored-copy deletes such a path. For a
    // configuration that it refuses, it neither writes nor deletes a file.
    private fun isVendored(
        from: String,
        path: String
    ): Boolean {
        val files = files ?: return false
        return path in files ||
            (
                directories.any { path.startsWith("$it/") } &&
                    trees.diffs.blob(from, path) != null &&
                    copies.all { trees.diffs.blob(from, it.wrapper) != null }
            )
    }

    private fun listed(
        from: String,
        to: String,
        path: String
    ): Boolean {
        val exemption = review.exempt.firstOrNull { it.path.matches(path) }
        val pattern = exemption?.lines
        return when {
            exemption == null -> {
                false
            }

            pattern == null -> {
                true
            }

            else -> {
                change(from, to, path)?.let { (removed, added) ->
                    val changed = removed + added
                    changed.isNotEmpty() && changed.all { pattern.containsMatchIn(it) }
                } == true
            }
        }
    }

    private fun lines(
        from: String,
        to: String,
        path: String,
        rule: (List<String>, List<String>) -> Boolean
    ): Boolean {
        val change = change(from, to, path) ?: return false
        return rule(change.removed, change.added)
    }

    // ADR-009 Git ends a line only at a line feed, but a reader of the file can also end one at a carriage return.
    // A mode change has no lines, so a rule for lines cannot accept it
    private fun change(
        from: String,
        to: String,
        path: String
    ): Diffs.Change? =
        trees.diffs.change(from, to, path).takeIf { change ->
            !change.mode && (change.removed + change.added).none { '\r' in it }
        }

    private fun pin(
        removed: List<String>,
        added: List<String>
    ): Boolean {
        val old = removed.singleOrNull()
        val new = added.singleOrNull()?.takeIf(CHECKSUM::containsMatchIn)
        val before = old?.let { PIN.find(it)?.groupValues?.get(1) }
        val after = new?.let { PIN.find(it)?.groupValues?.get(1) }
        return before != null &&
            after != null &&
            (Versions.compare(after, before) ?: 0) > 0 &&
            withoutVersion(old, before) == withoutVersion(new, after)
    }

    private fun withoutVersion(
        line: String,
        version: String
    ): String = CHECKSUM.replace(line.replace(version, VERSION_MARK), CHECKSUM_MARK)

    private fun verification(
        from: String,
        to: String
    ): Boolean {
        val old = trees.diffs.text(from, VERIFICATION)?.let(VerificationMetadata::parse)
        val new = trees.diffs.text(to, VERIFICATION)?.let(VerificationMetadata::parse)
        return old != null && new != null && old.moves(new)
    }

    companion object {
        private fun copies(
            trees: Trees,
            configs: List<Config>
        ): List<VendoredCopy>? =
            configs
                .map { VendoredCopy.of(trees.root, it, BuildVersion.CURRENT) }
                .takeIf { null !in it }
                ?.filterNotNull()

        private const val VERIFICATION = "gradle/verification-metadata.xml"
        private val MISE_CONFIGS =
            setOf(
                "mise.toml",
                ".mise.toml",
                "mise/config.toml",
                ".mise/config.toml",
                ".config/mise.toml",
                ".config/mise/config.toml",
                ".config/code-slop/mise.toml"
            )
        private val PIN = Regex("""^\s*["']?http:code-slop-cli["']?\s*=\s*\{.*\bversion\s*=\s*["']([^"']+)["']""")
        private val CHECKSUM = Regex("""\bchecksum\s*=\s*["']sha256:[0-9a-f]{64}["']""")
        private const val VERSION_MARK = "<version>"
        private const val CHECKSUM_MARK = "checksum = <checksum>"
    }
}
