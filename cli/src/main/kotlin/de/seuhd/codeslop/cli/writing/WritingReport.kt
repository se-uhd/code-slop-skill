package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.catalog.Detection
import de.seuhd.codeslop.cli.catalog.Profile
import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.check.AvoidedWords
import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.checks.comments.CommentExtractor
import de.seuhd.codeslop.cli.checks.comments.CommentSyntax
import de.seuhd.codeslop.cli.checks.markdown.MarkdownLines
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.Glob
import de.seuhd.codeslop.cli.vendor.Layout
import de.seuhd.codeslop.cli.writing.detectors.TitleCaseDetector
import java.nio.file.Path
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

/**
 * The findings of every writing rule in the text of a repository, for the review skills and for a measurement. The
 * text is the comments and the messages of every language, the Markdown files, and the commit messages of a range.
 * Unlike the checks, it ignores `[writing] kinds`, and it reports the candidates of the heuristic rules on request.
 * `[writing] exclude`, the copies of `vendor`, and the generated files of the language adapters stay out.
 */
class WritingReport(
    private val root: Path,
    private val config: Config,
    private val catalog: Catalog = Catalog.bundled
) {
    private val table = config.table("writing")
    private val fixtures = WritingChecks.FIXTURES.map(::Glob)

    /** The entries of `[writing] exclude`, which the report leaves out and the command line names. */
    val exclusions: List<WritingExclusion> = WritingExclusion.of(table)
    private val layout = Layout(config.table("vendor"), Resources.bundled(), "")
    private val extraCalls = config.strings("messages.calls").orEmpty().map(::Regex)
    private val writing by lazy {
        Writing(
            WritingRule.of(catalog),
            WritingContext(AvoidedWords.forRepository(config, root), WritingSettings.maxSentenceWords(table))
        )
    }

    /**
     * The findings in [kinds] of text, in the files of [paths] or of the whole repository, and in the commits of
     * [range], at most [maxCount] of them. With [candidates], the heuristic rules count too.
     */
    fun findings(
        kinds: Set<TextKind>,
        paths: List<String>,
        range: String?,
        maxCount: Int?,
        candidates: Boolean
    ): List<WritingFinding> {
        val detections = detections(candidates)
        val files =
            paths
                .ifEmpty {
                    Git.paths(root, "ls-files", "-z", "--cached", "--others", "--exclude-standard").orEmpty()
                }.filter { path -> !excluded(path) && !layout.manages(path) && !generated(path) }
        val passages =
            files.sorted().associateWith { path ->
                val file = root.resolve(path)
                if (file.isRegularFile()) passages(path, file.readText(), kinds) else emptyList()
            }
        val properNouns = TitleCaseDetector.properNouns(passages.values.flatten().filter { it.kind == TextKind.DOC })
        val ofFiles = passages.values.flatMap { writing.findings(it, detections, properNouns) }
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
     * The findings in the files of [paths], read as texts of [kind], such as the description of a pull request as a
     * post. The report reads a file as a commit message for the kind `commit` and as Markdown for any other kind. With
     * [candidates], the heuristic rules count too.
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
                if (kind == TextKind.COMMIT) {
                    Sources.commit(path, text)
                } else {
                    Sources.markdown(path, MarkdownLines.split(text)).map { it.copy(kind = kind) }
                }
            writing.findings(passages, detections)
        }
    }

    private fun detections(candidates: Boolean) =
        setOfNotNull(Detection.DETERMINISTIC, Detection.HEURISTIC.takeIf { candidates })

    /** Whether a review judges [finding], as a finding of a heuristic rule or of a candidate kind of its rule. */
    fun candidate(finding: WritingFinding): Boolean = finding.candidate

    private fun passages(
        path: String,
        text: String,
        kinds: Set<TextKind>
    ): List<Passage> {
        val language = Languages.of(path)
        return when {
            path.lowercase().endsWith(".md") -> {
                if (TextKind.DOC in kinds) Sources.markdown(path, MarkdownLines.split(text)) else emptyList()
            }

            language == null -> {
                emptyList()
            }

            else -> {
                val file = SourceFile(path, language, text)
                val comments =
                    if (TextKind.COMMENT in
                        kinds
                    ) {
                        Sources.comments(path, extractor(language).groups(file))
                    } else {
                        emptyList()
                    }
                val test = language.testPatterns.any { it.containsMatchIn(path) }
                comments + if (TextKind.MESSAGE in kinds && !test) Sources.messages(file, extraCalls) else emptyList()
            }
        }
    }

    private fun extractor(language: LanguageAdapter): CommentExtractor {
        val syntax =
            Profile.bundled.firstOrNull { it.id == "${language.id}/comments" }?.config?.let(
                CommentSyntax::from
            )
        return CommentExtractor(
            syntax ?: CommentSyntax.NONE,
            ExemptionComment.from(
                config,
                catalog.rules
                    .map {
                        it.id
                    }.toSet()
            )
        )
    }

    private fun excluded(path: String): Boolean =
        exclusions.any { it.matches(path) } || fixtures.any { it.matches(path) }

    private fun generated(path: String): Boolean {
        val language = Languages.of(path) ?: return false
        return language.generated.any { Glob(it).matches(path) }
    }

    private fun commits(
        range: String,
        maxCount: Int?
    ): List<Pair<String, String>> {
        val args =
            listOf("log", "--no-merges", "-z", "--format=%H%n%B") + listOfNotNull(maxCount?.let { "--max-count=$it" }) +
                range +
                "--"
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
