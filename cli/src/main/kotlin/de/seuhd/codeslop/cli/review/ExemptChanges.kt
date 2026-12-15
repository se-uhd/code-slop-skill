package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.checks.markdown.Versions
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.GitHooksPath
import de.seuhd.codeslop.cli.util.BuildVersion
import de.seuhd.codeslop.cli.vendor.Vendor
import de.seuhd.codeslop.cli.vendored.VendoredTexts

/**
 * Decides whether a change of the tree is exempt from review (ADR 016). Each changed file must be a vendored copy with
 * the text of this version, or a code-slop pin that moves to a later version and changes only the version and the
 * checksum. Pins are in the mise configuration and in `gradle/verification-metadata.xml`. A path in `[review] exempt`
 * passes when its changed lines match its pattern. Changes to the configuration, the `vendor` manifest, or a Git hook
 * are never exempt. The [configs] come from the remote commits, and the stricter value of each key applies: every
 * manifest and hook directory counts, and only the copies that every configuration vendors.
 */
class ExemptChanges(
    private val trees: Trees,
    private val configs: List<Config>,
    private val review: ReviewConfig = configs.map { ReviewConfig(it) }.reduce(ReviewConfig::stricter),
    /** The files that `vendor` writes, or null when it refuses a configuration, and then no change counts as a copy. */
    vendoredFiles: () -> Map<String, String>? = {
        configs
            .map { Vendor.of(trees.root, it, BuildVersion.CURRENT)?.files() }
            .takeIf { null !in it }
            ?.filterNotNull()
            ?.reduce { kept, other -> kept.filter { (path, text) -> other[path] == text } }
    }
) {
    private val files by lazy(vendoredFiles)
    private val manifests = configs.map { VendoredTexts.manifest(it.table("vendor")) }.toSet()
    private val hooks = configs.map { GitHooksPath.of(it).trimEnd('/') }.toSet()

    /** The changed lines per file from the commit or tree [from] to [to], without the files with an exempt change. */
    fun reviewed(
        from: String,
        to: String
    ): Map<String, Int> = trees.diffs.changedLines(from, to).filterKeys { !exempt(from, to, it) }

    /** Whether each change from the commit [from] to the commit [to] is exempt. */
    fun exempt(
        from: String,
        to: String
    ): Boolean {
        val paths = trees.diffs.changedLines(from, to).keys
        return paths.isNotEmpty() && paths.all { exempt(from, to, it) }
    }

    private fun exempt(
        from: String,
        to: String,
        path: String
    ): Boolean =
        when {
            path in Config.FILE_NAMES || path in manifests || hooks.any { path.startsWith("$it/") } -> {
                false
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

    // ADR-016 a path that vendor writes, or a path below its data folder in the commit [from], because vendor deletes
    // such a path. For a configuration that vendor refuses, vendor neither writes nor deletes a file.
    private fun isVendored(
        from: String,
        path: String
    ): Boolean {
        val files = files ?: return false
        return path in files || (path.startsWith(VendoredTexts.DATA_DIR + "/") && trees.diffs.blob(from, path) != null)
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

    // ADR-016 Git ends a line only at a line feed, but a reader of the file can also end one at a carriage return.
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
        private const val VERIFICATION = "gradle/verification-metadata.xml"
        private val MISE_CONFIGS =
            setOf(
                "mise.toml",
                ".mise.toml",
                "mise/config.toml",
                ".mise/config.toml",
                ".config/mise.toml",
                ".config/mise/config.toml"
            )
        private val PIN = Regex("""^\s*["']?http:code-slop-cli["']?\s*=\s*\{.*\bversion\s*=\s*["']([^"']+)["']""")
        private val CHECKSUM = Regex("""\bchecksum\s*=\s*["']sha256:[0-9a-f]{64}["']""")
        private const val VERSION_MARK = "<version>"
        private const val CHECKSUM_MARK = "checksum = <checksum>"
    }
}
