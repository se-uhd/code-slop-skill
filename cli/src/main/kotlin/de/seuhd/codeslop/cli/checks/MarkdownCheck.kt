package de.seuhd.codeslop.cli.checks

import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.checks.markdown.Compatibility
import de.seuhd.codeslop.cli.checks.markdown.MarkdownFiles
import de.seuhd.codeslop.cli.checks.markdown.MarkdownLimits
import de.seuhd.codeslop.cli.checks.markdown.MarkdownLines
import de.seuhd.codeslop.cli.checks.markdown.MarkdownWording
import de.seuhd.codeslop.cli.checks.markdown.RuleIndex
import de.seuhd.codeslop.cli.checks.markdown.RuleIndexSettings
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.RepositoryPaths
import de.seuhd.codeslop.cli.writing.WritingChecks
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.readText

/**
 * Checks each Markdown file of [MarkdownFiles] against its entry in the limits file of the table `[markdown]`, and
 * checks that the generated lists of rule files match the front matter of the rule files. With `--fix`, it rewrites
 * these lists first. Given files, it reports their violations and those of the files whose limits depend on them.
 * `no-avoided-words-in-markdown` and the writing rules apply as `MarkdownWording` describes, also in a repository
 * without a limits file, unless its configuration sets the path of one.
 */
class MarkdownCheck : Check {
    override val name = "check-markdown"

    override fun check(request: CheckRequest): CheckResult =
        try {
            val problems =
                WritingChecks(request.config, request.root).problems +
                    MarkdownFiles.problems(request.config.table("markdown"))
            if (problems.isEmpty()) checkFiles(request) else CheckResult(failures = problems)
        } catch (e: IllegalArgumentException) {
            CheckResult(failures = listOf(e.message ?: e.toString()))
        } catch (e: IllegalStateException) {
            CheckResult(failures = listOf(e.message ?: e.toString()))
        }

    private fun checkFiles(request: CheckRequest): CheckResult {
        val config = request.config.table("markdown")
        val limitsPath = config.string("limits") ?: DEFAULT_LIMITS
        val limitsFile = RepositoryPaths.resolve(request.root, limitsPath, "[markdown] limits")
        if (!limitsFile.isRegularFile()) return withoutLimits(request, config, limitsPath)
        val limits =
            MarkdownLimits.parse(
                limitsFile.readText(),
                limitsPath,
                config.string("max-lines-advice") ?: MarkdownLimits.DEFAULT_MAX_LINES_ADVICE,
                Compatibility(
                    blankLineEndsBullet = config.bool("changelog-blank-line-ends-bullet") ?: false,
                    adrBullets = config.strings("adr-bullets"),
                    adrStatusMessage = config.string("adr-status-message"),
                    prefaceSection = config.bool("preface-is-section") ?: false,
                    skipSingleWords = config.bool("line-length-skips-single-words") ?: false
                ),
                RuleIndexSettings.folder(config)
            )
        val ruleIndex = RuleIndexSettings.from(config)
        val (stale, unmatched) =
            ruleIndex?.let { checkRuleIndex(request.root, it, limits.lineLength, request.fix) }
                ?: (emptyList<Violation>() to emptyList())
        return when (request.only) {
            null -> CheckResult(checkLimits(request, config, limits, ruleIndex, stale + unmatched))
            RULE_INDEX -> CheckResult(staleLists(stale, ruleIndex) + unmatched)
            else -> CheckResult(failures = listOf(part(request)))
        }
    }

    private fun withoutLimits(
        request: CheckRequest,
        config: Config,
        limitsPath: String
    ): CheckResult {
        if (config.string("limits") != null) {
            return CheckResult(failures = listOf("The limits file $limitsPath does not exist."))
        }
        val requested =
            (request.target as? CheckTarget.Files)?.paths.orEmpty().map {
                RepositoryPaths.relative(request.root, it)
            }
        val violations = MarkdownWording(request.config, request.root).violations(files(request.root, config))
        return when (request.only) {
            null -> CheckResult(if (requested.isEmpty()) violations else violations.filter { it.path in requested })
            RULE_INDEX -> CheckResult()
            else -> CheckResult(failures = listOf(part(request)))
        }
    }

    private fun files(
        root: Path,
        config: Config
    ): Map<String, List<String>> =
        MarkdownFiles.of(root, config).associateWith { MarkdownLines.split(root.resolve(it).readText()) }

    private fun checkLimits(
        request: CheckRequest,
        config: Config,
        limits: MarkdownLimits,
        ruleIndex: RuleIndexSettings?,
        stale: List<Violation>
    ): List<Violation> {
        val files = files(request.root, config)
        val violations =
            buildList {
                addAll(limits.check(files))
                addAll(MarkdownWording(request.config, request.root).violations(files))
                addAll(stale.takeIf { ruleIndex?.inLimits != false }.orEmpty())
            }
        val requested =
            (request.target as? CheckTarget.Files)?.paths.orEmpty().map {
                RepositoryPaths.relative(request.root, it)
            }
        val folder = RuleIndexSettings.folder(config)
        return if (requested.isEmpty()) {
            violations
        } else {
            violations.filter { related(it, requested, limits, ruleIndex, folder) }
        }
    }

    private fun staleLists(
        stale: List<Violation>,
        settings: RuleIndexSettings?
    ): List<Violation> {
        val message = settings?.staleMessage ?: return stale
        return listOf(Violation("", null, message.replace("{targets}", stale.joinToString { it.path })))
            .takeIf { stale.isNotEmpty() }
            .orEmpty()
    }

    private fun checkRuleIndex(
        root: Path,
        settings: RuleIndexSettings,
        lineLength: Int,
        fix: Boolean
    ): Pair<List<Violation>, List<Violation>> {
        val folder = RepositoryPaths.resolve(root, settings.folder.trimEnd('/'), "[markdown.rule-index] folder")
        val rules =
            if (Files.isDirectory(folder)) {
                Files
                    .list(folder)
                    .use { paths ->
                        paths.filter { it.isRegularFile() && it.name.endsWith(".md") }.toList()
                    }.associate { it.name to MarkdownLines.split(it.readText()) }
            } else {
                emptyMap()
            }
        val index = RuleIndex(rules, settings, lineLength)
        val files =
            settings.targets.associateWith {
                RepositoryPaths.resolve(
                    root,
                    it,
                    "[markdown.rule-index] targets"
                )
            }
        val unmatched =
            if (settings.checkPaths) {
                index.unmatched(allFiles(root)).map { (rule, message) -> Violation(rule, null, message) }
            } else {
                emptyList()
            }
        val stale =
            files.filterValues { it.isRegularFile() }.mapNotNull { (target, file) ->
                val text = file.readText()
                val generated = index.render(target, text)
                when {
                    generated == text -> {
                        null
                    }

                    fix && !Git.ignored(root, target) -> {
                        null.also { RepositoryPaths.write(file, generated) }
                    }

                    else -> {
                        Violation(
                            target,
                            null,
                            "the list of the rule files differs from the front matter of ${settings.folder}*.md. Run " +
                                "${settings.command} instead of editing the list."
                        )
                    }
                }
            }
        return stale to unmatched
    }

    private fun allFiles(root: Path): List<String> =
        Git
            .run(root, "ls-files", "-z", "--cached", "--others", "--exclude-standard")
            ?.split('\u0000')
            ?.filter { it.isNotEmpty() && root.resolve(it).isRegularFile() }
            .orEmpty()

    private fun related(
        violation: Violation,
        requested: List<String>,
        limits: MarkdownLimits,
        ruleIndex: RuleIndexSettings?,
        folder: String
    ): Boolean {
        val rule = requested.any { it.startsWith(folder) }
        return violation.path in requested ||
            violation.path.split(" and ").any { it in requested } ||
            requested.any { it.startsWith(violation.path + "/") } ||
            limits.templateOf(violation.path) in requested ||
            (rule && (limits.includesUnscopedRules(violation.path) || violation.path in ruleIndex?.targets.orEmpty()))
    }

    private companion object {
        const val DEFAULT_LIMITS = "config/markdown/limits.yml"
        const val RULE_INDEX = "rule-index"

        fun part(request: CheckRequest) = "check-markdown has no part ${request.only}."
    }
}
