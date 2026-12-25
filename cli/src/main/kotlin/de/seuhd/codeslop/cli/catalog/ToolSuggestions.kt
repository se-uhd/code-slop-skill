package de.seuhd.codeslop.cli.catalog

import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.check.Reasons
import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.tests.ScanContext
import de.seuhd.codeslop.cli.tests.TestFiles
import de.seuhd.codeslop.cli.util.Glob
import java.nio.file.Path

/**
 * The tools of `code-slop suggest-tools` (ADR 022): each tool in `[[native]]` of a profile that applies to the
 * repository at [root], which the repository neither runs nor declines in `[tools] declined`. A comment profile applies
 * to a language of the repository, a test profile to a test file that it would scan, and a profile of the kind `tools`
 * to a file that its `files` match. A tool runs when a file matches an entry of its `configured`.
 */
class ToolSuggestions(
    private val root: Path,
    private val config: Config,
    private val profiles: List<Profile> = Profile.bundled,
    languages: List<LanguageAdapter> = Languages.all
) {
    /** A tool of a profile that applies, with the profile ID, its rules, and the rule IDs that it decides. */
    data class Tool(
        val name: String,
        val profile: String,
        val rules: List<String>,
        val covers: List<String>,
        /** The group of tools of which a repository runs one, from the field `one-of`, or null. */
        val oneOf: String?,
        val runs: Boolean
    )

    private val testFiles = TestFiles(root, config, languages)
    private val context = ScanContext(root, config, testFiles, profiles, null, languages)
    private val files = context.repositoryFiles
    private val languagesOfFiles: Set<String> by lazy {
        files.mapNotNull { Languages.of(root, it, languages)?.id }.toSet()
    }

    /** The tools of the profiles that apply, in the order of the profile IDs. */
    val tools: List<Tool> by lazy {
        profiles.filter(::applies).sortedBy { it.id }.flatMap { profile ->
            profile.config.tables(NATIVE).map { native ->
                Tool(
                    native.string("tool").orEmpty(),
                    profile.id,
                    native.strings("rules").orEmpty(),
                    native.strings("covers").orEmpty(),
                    native.string(ONE_OF),
                    runs(native)
                )
            }
        }
    }

    /**
     * The tools that the repository neither runs nor declines, each as a row `tool`, and the entries of
     * `[tools] declined` without a reason or with a tool that no profile names, each as a finding of the configuration
     * file that starts with the key, `[tools.declined] reason` or `[tools.declined] tool`.
     */
    fun check(): CheckResult {
        val source = config.name ?: Config.FILE_NAMES.first()
        val declined = declined()
        val named = profiles.flatMap { profile -> profile.config.tables(NATIVE).mapNotNull { it.string("tool") } }
        val issues =
            declined.flatMap { [tool, reason] ->
                listOfNotNull(
                    Issue(source, null, "$ENTRY reason of $tool is missing or holds no letter.", kind = WITHOUT_REASON)
                        .takeIf { !Reasons.given(reason) },
                    Issue(
                        source,
                        null,
                        "$ENTRY tool is \"$tool\", which no profile of code-slop names.",
                        kind = UNKNOWN
                    ).takeIf { tool !in named }
                )
            }
        val decided = declined.filter { Reasons.given(it.second) }.map { it.first }.toSet()
        val satisfied = tools.filter { it.runs || it.name in decided }.mapNotNull { it.oneOf }.toSet()
        val missing =
            tools
                .filter { !it.runs && it.name !in decided && (it.oneOf == null || it.oneOf !in satisfied) }
                .groupBy { it.name }
        val notes =
            missing.map { [name, entries] ->
                val decides = entries.flatMap { it.covers }.distinct()
                val rules = entries.flatMap { it.rules }.distinct().joinToString("; ")
                val what = if (decides.isEmpty()) "" else " decides parts of ${decides.joinToString(", ")} and"
                row(
                    TOOL,
                    "$name (${entries.joinToString(", ") { it.profile }})$what checks: $rules. Run it in the build, " +
                        "or decline it in [tools] declined of $source with a reason."
                )
            }
        return CheckResult(issues = issues, notes = notes)
    }

    private fun declined(): List<Pair<String, String>> =
        config.tables(DECLINED).map { it.string("tool").orEmpty().trim() to it.string("reason")?.trim().orEmpty() }

    private fun applies(profile: Profile): Boolean =
        when (profile.kind) {
            Profile.TESTS -> {
                files.any { path ->
                    val language = testFiles.languageOf(path)
                    language?.id == profile.language &&
                        context.sources.of(path, language)?.let { context.applies(profile.id, it) } == true
                }
            }

            TOOLS -> {
                profile.config
                    .strings(FILES)
                    .orEmpty()
                    .map(::Glob)
                    .any { glob -> files.any(glob::matches) }
            }

            else -> {
                profile.language in languagesOfFiles
            }
        }

    private fun runs(native: Config): Boolean =
        native.tables(CONFIGURED).any { entry ->
            val glob = Glob(entry.string("file").orEmpty())
            val contains = entry.string("contains")?.let(::Regex)
            files.filter(glob::matches).any { path ->
                contains == null || context.read(path)?.let(contains::containsMatchIn) == true
            }
        }

    companion object {
        /** The kind of a profile that only names tools for the files that its `files` match. */
        const val TOOLS = "tools"

        private const val NATIVE = "native"
        private const val CONFIGURED = "configured"
        private const val FILES = "files"
        private const val ONE_OF = "one-of"
        private const val DECLINED = "tools.declined"
        private const val ENTRY = "[$DECLINED]"
        private const val TOOL = "tool"
        private const val WITHOUT_REASON = "declined-tool-without-reason"
        private const val UNKNOWN = "unknown-declined-tool"
    }
}
