package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.catalog.Detection
import de.seuhd.codeslop.cli.check.CheckedFiles
import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.checks.comments.CommentExtractor
import de.seuhd.codeslop.cli.checks.comments.CommentPolicy
import de.seuhd.codeslop.cli.checks.comments.CommentSyntax
import de.seuhd.codeslop.cli.checks.markdown.MarkdownExemptions
import de.seuhd.codeslop.cli.checks.markdown.MarkdownLines
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.Allowances
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.hasGeneratedHeader
import de.seuhd.codeslop.cli.writing.detectors.TitleCaseDetector
import java.nio.file.Path
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

/**
 * Reports the findings of every writing rule in a repository, for the review skills and for measurements. It reads
 * the comments and messages in every language, the Markdown files, the instructions ([Instructions]), and the commit
 * messages in a range. Unlike the checks, it ignores `[writing] kinds` and reports heuristic candidates on request.
 * It reads the files that the checks read ([CheckedFiles]), except a source file with a generated header. As in the
 * checks, an exemption comment with the key of a rule exempts lines of a comment or a Markdown file from that rule.
 */
class WritingReport(
    private val root: Path,
    private val config: Config,
    private val catalog: Catalog = Catalog.bundled
) {
    private val checked = CheckedFiles(root, config)

    /** The entries of `[writing] exclude`, which the report leaves out and the command line prints. */
    val exclusions: List<WritingExclusion> = checked.exclusions
    private val messages = MessageSettings.of(config)
    private val directives by lazy { CommentPolicy.from(config.table("comments")).directivePatterns() }
    private val exemptionComment by lazy { ExemptionComment.from(config, catalog.rules.map { it.id }.toSet()) }
    private val writing by lazy { Writing(WritingRule.of(catalog), WritingContext.of(config, root)) }

    /**
     * The findings in [kinds] of text, in the files at [paths] or in the whole repository when [paths] is null, and in
     * at most [maxCount] commits of [range]. With [candidates], the heuristic rules count too.
     */
    fun findings(
        kinds: Set<TextKind>,
        paths: List<String>?,
        range: String?,
        maxCount: Int?,
        candidates: Boolean
    ): List<WritingFinding> {
        val detections = detections(candidates)
        val files = checked.of(paths?.map { Path.of(it) })
        val scopes =
            files.sorted().flatMap { path ->
                val file = root.resolve(path)
                if (file.isRegularFile()) scopes(path, file.readText(), kinds) else emptyList()
            }
        val documents = scopes.flatMap { it.passages }.filter { it.kind == TextKind.DOC }
        val properNouns = TitleCaseDetector.properNouns(documents)
        val ofFiles =
            scopes
                .flatMap { scope ->
                    writing.findings(scope.passages, detections, properNouns).filterNot {
                        scope.exempt(it.rule, it.line)
                    }
                }.distinct()
                .sortedWith(writing.order)
        val ofCommits =
            if (range == null || TextKind.COMMIT !in kinds) {
                emptyList()
            } else {
                commits(range, maxCount).flatMap { (label, message) ->
                    writing.findings(Sources.commit(label, message), detections)
                }
            }
        return ofFiles + ofCommits
    }

    /**
     * The findings in the files at [paths], read as texts of [kind], such as a pull request description as a `post`. It
     * reads a file as a commit message for `commit`, through [Instructions.passages] for `instruction`, and as Markdown
     * for any other kind. With [candidates], the heuristic rules count too.
     */
    fun texts(
        kind: TextKind,
        paths: List<String>,
        candidates: Boolean
    ): List<WritingFinding> {
        val detections = detections(candidates)
        return paths.flatMap { path ->
            val text = root.resolve(path).readText()
            val passages =
                when (kind) {
                    TextKind.COMMIT -> Sources.commit(path, text)
                    TextKind.INSTRUCTION -> Instructions.passages(path, text)
                    else -> Sources.markdown(path, MarkdownLines.split(text)).map { it.copy(kind = kind) }
                }
            writing.findings(passages, detections)
        }
    }

    private fun detections(candidates: Boolean) =
        setOfNotNull(Detection.DETERMINISTIC, Detection.HEURISTIC.takeIf { candidates })

    /** Whether a review judges [finding], as for a heuristic rule or a candidate kind of its rule. */
    fun candidate(finding: WritingFinding): Boolean = finding.candidate

    private class Scope(
        val passages: List<Passage>,
        val exempt: (String, Int) -> Boolean = { _, _ -> false }
    )

    private fun scopes(
        path: String,
        text: String,
        kinds: Set<TextKind>
    ): List<Scope> {
        val language = Languages.of(path) { text }
        val instructions =
            if (TextKind.INSTRUCTION in kinds && Instructions.covers(path)) Instructions.passages(path, text) else null
        return when {
            path.lowercase().endsWith(".md") -> {
                val lines = MarkdownLines.split(text)
                val exemptions = MarkdownExemptions(lines, exemptionComment)
                val exempt = { rule: String, line: Int -> exemptions.covers(rule, line - 1) }
                listOfNotNull(
                    Scope(Sources.markdown(path, lines), exempt).takeIf { TextKind.DOC in kinds },
                    instructions?.let { Scope(it, exempt) }
                )
            }

            instructions != null -> {
                listOf(Scope(instructions))
            }

            language == null || hasGeneratedHeader(text) -> {
                emptyList()
            }

            else -> {
                val file = SourceFile(path, language, text)
                val comments =
                    if (TextKind.COMMENT in kinds) {
                        val allowances = Allowances(file, exemptionComment)
                        listOf(Scope(Sources.comments(path, extractor(language).groups(file)), allowances::covers))
                    } else {
                        emptyList()
                    }
                val test = language.testPatterns.any { it.containsMatchIn(path) }
                val messages =
                    if (TextKind.MESSAGE in kinds && !test) Sources.messages(file, messages) else emptyList()
                comments + Scope(messages)
            }
        }
    }

    private fun extractor(language: LanguageAdapter): CommentExtractor =
        CommentExtractor(CommentSyntax.of(language.id, directives), exemptionComment) {
            CommentSyntax.of(it.id, directives)
        }

    private fun commits(
        range: String,
        maxCount: Int?
    ): List<Pair<String, String>> {
        val args =
            buildList {
                addAll(listOf("log", "--no-merges", "-z", "--format=%H%n%B"))
                addAll(listOfNotNull(maxCount?.let { "--max-count=$it" }))
                add(range)
                add("--")
            }
        val log = if (range.startsWith("-")) null else Git.run(root, *args.toTypedArray())
        return log.orEmpty().split('\u0000').filter { it.isNotBlank() }.map { record ->
            val sha = record.substringBefore('\n')
            "commit ${sha.take(SHORT_SHA)}" to record.substringAfter('\n')
        }
    }

    private companion object {
        const val SHORT_SHA = 7
    }
}
