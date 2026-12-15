package de.seuhd.codeslop.cli.tests

import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.ConfigException
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.util.UnsafePathException
import java.nio.file.Path

/**
 * `change-weakens-test` for the configuration: what the configuration [current] of the working tree checks less than
 * that of a base revision. A change can stop the scan from checking a rule, a test file, a data file, or a form of the
 * exemption comment. It can also add a search to `[tests.searches]` that removes findings, drop a convention of
 * `[tests] conventions`, or turn off a hook. [Config.lenient] reads a value of the wrong type in the base as absent.
 * `scan-tests --check-baseline-against` and the hooks report the changes.
 */
class Loosening(
    base: Config,
    private val current: Config
) {
    private val base = base.lenient()

    /**
     * The changes, each as the end of a sentence that starts with "the configuration", such as
     * `turns off skip-without-reason`.
     */
    fun changes(): List<String> =
        buildList {
            addAll(files())
            addAll(heuristics())
            addAll(rules())
            addAll(searches())
            addAll(exemptions())
            addAll(bash())
            addAll(hooks())
        }

    private fun files(): List<String> {
        val excluded = TestFiles.exclusions(base).map { it.path }.toSet()
        val added = TestFiles.exclusions(current).map { it.path }.filter { it !in excluded }
        val dropped = { key: String -> base.strings(key).orEmpty() - current.strings(key).orEmpty().toSet() }
        return buildList {
            addAll(added.map { "adds $it to [tests] exclude" })
            addAll(dropped(INCLUDE).map { "drops $it from [tests] include" })
            addAll(dropped(DataFiles.KEY).map { "drops $it from [tests] data" })
            addAll(dropped(Decisions.CONVENTIONS).map { "drops $it from [tests] conventions" })
        }
    }

    private fun heuristics(): List<String> =
        listOfNotNull(
            "sets [tests] heuristics = \"${Scanner.REPORT}\", so the heuristic rules no longer fail".takeIf {
                (base.string(HEURISTICS) ?: Scanner.BASELINE) == Scanner.BASELINE &&
                    current.string(HEURISTICS) == Scanner.REPORT
            }
        )

    private fun rules(): List<String> {
        val ids = base.table(RULES).values.keys + current.table(RULES).values.keys
        return ids.sorted().flatMap { id ->
            val before = base.table("$RULES.$id")
            val after = current.table("$RULES.$id")
            if (before.bool(ENABLED) == false) emptyList() else rule(id, before, after)
        }
    }

    private fun rule(
        id: String,
        before: Config,
        after: Config
    ): List<String> {
        val table = "[tests.rules.$id]"
        val excluded = before.strings(EXCLUDE).orEmpty().toSet()
        val prefixes = after.strings(PREFIXES).orEmpty()
        val dropped = before.strings(PREFIXES).orEmpty().filter { id == BOUNDARY_CONSTANT && it !in prefixes }
        val default = Decisions.MIN_WORDS[id]
        val words = (before.int(MIN_WORDS) ?: default) to (after.int(MIN_WORDS) ?: default)
        val raised = default != null && words.let { (old, new) -> old != null && new != null && new > old }
        return buildList {
            addAll(listOfNotNull("turns off $id".takeIf { after.bool(ENABLED) == false }))
            addAll(
                after
                    .strings(EXCLUDE)
                    .orEmpty()
                    .filter { it !in excluded }
                    .map { "adds $it to $table exclude" }
            )
            addAll(dropped.map { "drops $it from $table prefixes" })
            addAll(listOfNotNull("raises $table min-words from ${words.first} to ${words.second}".takeIf { raised }))
        }
    }

    private fun searches(): List<String> =
        listOf(SearchSettings.CALLS, SearchSettings.PRESENT).flatMap { key ->
            val path = "${SearchSettings.TABLE}.$key"
            val before = base.strings(path).orEmpty().toSet()
            current
                .strings(path)
                .orEmpty()
                .filter { it !in before }
                .map { "adds $it to [tests.searches] $key" }
        }

    private fun exemptions(): List<String> {
        val before = base.strings(AFTER).orEmpty()
        val after = current.strings(AFTER).orEmpty()
        return if (before.isNotEmpty() && after.isEmpty()) {
            listOf("removes [exemptions] after, so a plain exemption comment counts")
        } else {
            after.filter { it !in before && (before.isNotEmpty() || plain(it)) }.map {
                "adds '$it' to [exemptions] after"
            }
        }
    }

    // ADR-005 the first pattern of [exemptions] after sets a prefix for the exemption comment, and it weakens the check
    // only when it also matches an empty prefix, because the plain comment then still counts
    private fun plain(pattern: String): Boolean = runCatching { Regex(pattern).matches("") }.getOrDefault(true)

    private fun bash(): List<String> {
        val before = base.string(BASH)
        val after = current.string(BASH)
        val change = if (after == null) "removes [tests.bats] bash" else "sets [tests.bats] bash to $after"
        val files =
            base.table(BASH_FILES).values.mapNotNull { (glob, version) ->
                val kept = current.table(BASH_FILES).values[glob] as? String
                val entry = "[tests.bats.bash-files] \"$glob\""
                val text = if (kept == null) "removes $entry" else "sets $entry to $kept"
                text.takeIf { version is String && newer(version, kept ?: after) }
            }
        val changes =
            buildList {
                if (before != null && newer(before, after)) add(change)
                addAll(files)
            }
        return changes.map { "$it, so ignored-check-status no longer flags [[ ]] and (( )) in the middle of a test" }
    }

    private fun newer(
        before: String,
        after: String?
    ): Boolean = old(before) && (after == null || !old(after))

    private fun hooks(): List<String> =
        listOf("tests", "stop").filter { base.bool("hook.$it") != false && current.bool("hook.$it") == false }.map {
            "turns off the hook with [hook] $it = false"
        }

    companion object {
        const val RULE = "change-weakens-test"

        /** The first word of each message after the rule key and before the revision, which [BaselineGuard] finds. */
        const val AGAINST = "Against"
        private const val INCLUDE = "tests.include"
        private const val HEURISTICS = "tests.heuristics"
        private const val RULES = "tests.rules"
        private const val ENABLED = "enabled"
        private const val EXCLUDE = "exclude"
        private const val PREFIXES = "prefixes"
        private const val MIN_WORDS = "min-words"
        private const val AFTER = "exemptions.after"
        private const val BASH = "tests.bats.bash"
        private const val BASH_FILES = "tests.bats.bash-files"
        private const val BOUNDARY_CONSTANT = "boundary-from-production-constant"
        private const val FOUR = 4

        private val CHECKED_BASH = KotlinVersion(FOUR, 1)

        private fun old(version: String): Boolean {
            val parts = version.split('.').map { it.toIntOrNull()?.coerceIn(0, KotlinVersion.MAX_COMPONENT_VALUE) ?: 0 }
            return KotlinVersion(parts.first(), parts.getOrElse(1) { 0 }) < CHECKED_BASH
        }

        /**
         * The [RULE] violations of [current], or of the configuration in the worktree [root], against each
         * configuration file at [commit], which [label] names, or against the defaults when [commit] is null. A
         * configuration that cannot be read, such as one in two files at once, is a violation itself, so a hook blocks.
         */
        fun violations(
            root: Path,
            commit: String?,
            label: String,
            current: Config? = null
        ): List<Violation> {
            val working =
                current ?: runCatching { Config.load(root) }.getOrElse { e ->
                    if (e !is ConfigException && e !is Toml.TomlException && e !is UnsafePathException) throw e
                    val toml = e is Toml.TomlException
                    val text = if (toml) "The configuration is not valid TOML: ${e.message}." else e.message
                    return listOf(Violation(Config.files(root).first(), null, "[$RULE] $text"))
                }
            val path = working.source?.let { root.relativize(it).toString() } ?: Config.FILE_NAMES.first()
            val bases = commit?.let { Config.committedFiles(root, it) }.orEmpty().ifEmpty { listOf(Config.EMPTY) }
            return bases.flatMap { Loosening(it, working).changes() }.distinct().map {
                Violation(path, null, "[$RULE] $AGAINST $label, the configuration $it.")
            }
        }
    }
}
