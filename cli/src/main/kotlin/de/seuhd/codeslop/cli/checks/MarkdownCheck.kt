package de.seuhd.codeslop.cli.checks

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.check.AvoidedWords
import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.checks.markdown.Compatibility
import de.seuhd.codeslop.cli.checks.markdown.MarkdownExemptions
import de.seuhd.codeslop.cli.checks.markdown.MarkdownLimits
import de.seuhd.codeslop.cli.checks.markdown.MarkdownLines
import de.seuhd.codeslop.cli.checks.markdown.RuleIndex
import de.seuhd.codeslop.cli.checks.markdown.RuleIndexSettings
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.Glob
import de.seuhd.codeslop.cli.util.RepositoryPaths
import de.seuhd.codeslop.cli.vendor.Layout
import de.seuhd.codeslop.cli.writing.Sources
import de.seuhd.codeslop.cli.writing.TextKind
import de.seuhd.codeslop.cli.writing.WritingChecks
import de.seuhd.codeslop.cli.writing.detectors.TitleCaseDetector
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.readText

/**
 * Checks each Markdown file that Git tracks or would track against its entry in the limits file of `[markdown]`, and
 * that the lists of the rule files match their front matter, which `--fix` writes first. Without a limits file, a
 * repository that does not name one has nothing to check. With files, it reports their violations and those of the
 * files whose limits depend on them. MD9 refuses the avoided words outside the front matter and the code blocks, and
 * the writing rules of `[writing] kinds` apply as well, each outside its exemption comments. Neither applies to the
 * copies that `vendor` manages, which code-slop checks in its own repository.
 */
class MarkdownCheck : Check {
    override val name = "check-markdown"

    override fun check(request: CheckRequest): CheckResult =
        try {
            val problems = WritingChecks(request.config, request.root).problems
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
        if (!limitsFile.isRegularFile()) {
            val configured = config.string("limits") != null
            return CheckResult(
                failures = listOfNotNull("The limits file $limitsPath does not exist.".takeIf { configured })
            )
        }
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
                )
            )
        val ruleIndex = RuleIndexSettings.from(config)
        val (stale, unmatched) =
            ruleIndex?.let { checkRuleIndex(request.root, it, limits.lineLength, request.fix) }
                ?: (emptyList<Violation>() to emptyList())
        return when (request.only) {
            null -> CheckResult(checkLimits(request, config, limits, ruleIndex, stale + unmatched))
            RULE_INDEX -> CheckResult(staleLists(stale, ruleIndex) + unmatched)
            else -> CheckResult(failures = listOf("check-markdown has no part ${request.only}."))
        }
    }

    private fun checkLimits(
        request: CheckRequest,
        config: Config,
        limits: MarkdownLimits,
        ruleIndex: RuleIndexSettings?,
        stale: List<Violation>
    ): List<Violation> {
        val files =
            markdownFiles(
                request.root,
                config.string("files") == "tree",
                config.strings("tree-exclude") ?: TREE_EXCLUDE
            ).associateWith { MarkdownLines.split(request.root.resolve(it).readText()) }
        val words = AvoidedWords.forRepository(request.config, request.root)
        val writing = WritingChecks(request.config, request.root)
        val exemptions =
            if (words.isEmpty && TextKind.DOC !in writing.kinds) {
                emptyMap()
            } else {
                val exemptionComment =
                    ExemptionComment.from(
                        request.config,
                        Catalog.bundled.rules
                            .map { it.id }
                            .toSet()
                    )
                val layout = Layout(request.config.table("vendor"), Resources.bundled(), "")
                files
                    .filterKeys { !layout.manages(it) }
                    .mapValues { (_, lines) -> MarkdownExemptions(lines, exemptionComment) }
            }
        val violations =
            limits.check(files) + vocabulary(files, exemptions, words) + prose(files, exemptions, writing) +
                stale.takeIf { ruleIndex?.inLimits != false }.orEmpty()
        val requested = (request.target as? CheckTarget.Files)?.paths.orEmpty().map { relative(request.root, it) }
        return if (requested.isEmpty()) violations else violations.filter { related(it, requested, limits, ruleIndex) }
    }

    private fun vocabulary(
        files: Map<String, List<String>>,
        exemptions: Map<String, MarkdownExemptions>,
        words: AvoidedWords
    ): List<Violation> =
        exemptions.toSortedMap().flatMap { (path, exemption) ->
            val text = MarkdownLines(files.getValue(path)).text().filterNot { exemption.covers(MD9, it.first) }
            exemption.invalid.map { (index, message) -> Violation(path, index + 1, message) } +
                text.flatMap { (index, line) ->
                    words.find(line).map {
                        Violation(
                            path,
                            index + 1,
                            "the line uses \"${it.word}\", which the repository avoids. Use instead: ${it.instead}."
                        )
                    }
                }
        }

    private fun prose(
        files: Map<String, List<String>>,
        exemptions: Map<String, MarkdownExemptions>,
        writing: WritingChecks
    ): List<Violation> {
        if (TextKind.DOC !in writing.kinds) return emptyList()
        val documents = files.toSortedMap().mapValues { (path, lines) -> Sources.markdown(path, lines) }
        val properNouns = TitleCaseDetector.properNouns(documents.values.flatten())
        return documents.filterKeys { writing.applies(TextKind.DOC, it) }.flatMap { (path, passages) ->
            writing.violations(passages, properNouns = properNouns) { rule, line ->
                exemptions.getValue(path).covers(rule, line - 1)
            }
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
        ruleIndex: RuleIndexSettings?
    ): Boolean {
        val rule =
            requested.any {
                it.startsWith(ruleIndex?.folder ?: MarkdownLimits.RULES) ||
                    it.startsWith(MarkdownLimits.RULES)
            }
        return violation.path in requested ||
            violation.path.split(" and ").any { it in requested } ||
            requested.any { it.startsWith(violation.path + "/") } ||
            limits.templateOf(violation.path) in requested ||
            (rule && (limits.includesUnscopedRules(violation.path) || violation.path in ruleIndex?.targets.orEmpty()))
    }

    private fun relative(
        root: Path,
        path: Path
    ): String = (if (path.isAbsolute) root.relativize(path) else path).normalize().invariantSeparatorsPathString

    private fun markdownFiles(
        root: Path,
        tree: Boolean,
        treeExclude: List<String>
    ): List<String> {
        val listed =
            if (tree) {
                null
            } else {
                Git.run(
                    root,
                    "ls-files",
                    "-z",
                    "--cached",
                    "--others",
                    "--exclude-standard",
                    "--",
                    "*.md"
                )
            }
        val excluded = (if (tree) treeExclude else OUTSIDE).map(::Glob)
        val paths =
            listed?.split('\u0000')?.filter { it.isNotEmpty() }?.distinct()
                ?: Files.walk(root).use { walk ->
                    walk
                        .filter { it.isRegularFile() && it.name.endsWith(".md") }
                        .map { root.relativize(it).invariantSeparatorsPathString }
                        .filter { path -> excluded.none { it.matches(path) } }
                        .sorted()
                        .toList()
                }
        return paths.filter { root.resolve(it).isRegularFile() }
    }

    private companion object {
        const val DEFAULT_LIMITS = "config/markdown/limits.yml"
        const val RULE_INDEX = "rule-index"
        const val MD9 = "MD9"
        private val OUTSIDE = listOf(".git/**", "**/build/**", "**/.gradle/**", "**/node_modules/**")
        private val TREE_EXCLUDE =
            listOf("**/build/**", "**/.gradle/**", ".git/**", ".claude/worktrees/**", "**/node_modules/**", ".idea/**")
    }
}
