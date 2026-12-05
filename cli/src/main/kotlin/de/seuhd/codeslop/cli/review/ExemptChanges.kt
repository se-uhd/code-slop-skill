package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.Cli
import de.seuhd.codeslop.cli.checks.markdown.Versions
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.vendor.Vendor

/**
 * Whether a change of the tree needs no review (ADR 016). Each changed file has to be a vendored copy with the text
 * of this version, or a pin of code-slop that moves to a later version and changes nothing but the version and the
 * checksum. A pin is in the mise configuration and in `gradle/verification-metadata.xml`. A path of `[review] exempt`
 * passes when its changed lines match its pattern. A change of the configuration, of the manifest of `vendor`, or of a
 * Git hook is never exempt. The [configs] are those of the commits of the remote, and the stricter one of each key
 * counts: each manifest and each directory of the hooks, and only the copies that each configuration vendors.
 */
class ExemptChanges(
    private val trees: Trees,
    private val configs: List<Config>,
    private val review: ReviewConfig = configs.map { ReviewConfig(it) }.reduce(ReviewConfig::stricter),
    vendored: () -> Map<String, String> = {
        configs
            .map { Vendor(trees.root, it, version = VERSION).files() }
            .reduce { kept, other -> kept.filter { (path, text) -> other[path] == text } }
    }
) {
    private val files by lazy(vendored)
    private val manifests = configs.map { it.string("vendor.manifest") ?: Vendor.MANIFEST }.toSet()
    private val hooks = configs.map { (it.string("hook.git-hooks-path") ?: DEFAULT_HOOKS).trimEnd('/') }.toSet()

    /** The changed lines of each file from the commit or tree [from] to [to] whose change is not exempt. */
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

            path in files || (path.startsWith(Vendor.DATA_DIR + "/") && trees.diffs.blob(from, path) != null) -> {
                trees.diffs.blob(to, path) == files[path]?.let(trees.diffs::hash)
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
                trees.diffs.change(from, to, path).let { (removed, added) ->
                    (removed + added).all { pattern.containsMatchIn(it.text) }
                }
            }
        }
    }

    private fun lines(
        from: String,
        to: String,
        path: String,
        rule: (List<String>, List<String>) -> Boolean
    ): Boolean {
        val change = trees.diffs.change(from, to, path)
        return rule(change.removed.map { it.text }, change.added.map { it.text })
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
        val change = trees.diffs.change(from, to, VERIFICATION)
        val old =
            trees.diffs
                .text(from, VERIFICATION)
                ?.lines()
                .orEmpty()
        val new =
            trees.diffs
                .text(to, VERIFICATION)
                ?.lines()
                .orEmpty()
        val inside =
            change.removed.all { inComponent(old, it.number) } && change.added.all { inComponent(new, it.number) }
        val before = change.removed.mapNotNull { COMPONENT.find(it.text)?.groupValues?.get(1) }
        val after = change.added.mapNotNull { COMPONENT.find(it.text)?.groupValues?.get(1) }
        val later = before.all { b -> after.all { a -> (Versions.compare(a, b) ?: 0) > 0 } }
        return inside && after.isNotEmpty() && later
    }

    private fun inComponent(
        lines: List<String>,
        number: Int
    ): Boolean {
        val above = lines.take(number).asReversed()
        val opening = above.indexOfFirst { OPENING.containsMatchIn(it) }
        val closing =
            above
                .withIndex()
                .drop(1)
                .firstOrNull { "</component>" in it.value }
                ?.index ?: Int.MAX_VALUE
        return opening in 0 until closing && COMPONENT.containsMatchIn(above[opening])
    }

    companion object {
        private val VERSION: String = Cli.VERSION
        private const val DEFAULT_HOOKS = ".githooks"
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
        private val COMPONENT = Regex("""<component group="de\.seuhd\.codeslop" name="[^"]+" version="([^"]+)"""")
        private val OPENING = Regex("""<component\s""")
        private const val VERSION_MARK = "<version>"
        private const val CHECKSUM_MARK = "checksum = <checksum>"
    }
}
