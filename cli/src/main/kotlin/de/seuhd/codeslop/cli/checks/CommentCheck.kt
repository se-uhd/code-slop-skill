package de.seuhd.codeslop.cli.checks

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.CheckedFiles
import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.check.SuppressionComment
import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.checks.comments.CommentExtractor
import de.seuhd.codeslop.cli.checks.comments.CommentGroup
import de.seuhd.codeslop.cli.checks.comments.CommentPolicy
import de.seuhd.codeslop.cli.checks.comments.CommentRules
import de.seuhd.codeslop.cli.checks.comments.CommentSuppressions
import de.seuhd.codeslop.cli.checks.comments.CommentSyntax
import de.seuhd.codeslop.cli.checks.comments.Contracts
import de.seuhd.codeslop.cli.checks.comments.LongCommentLines
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.util.Glob
import de.seuhd.codeslop.cli.util.UnsafePathException
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

/**
 * Checks the comments in the requested files, or in all files of the repository, that [CheckedFiles] selects. In the
 * languages of `[comments] languages`, the rules of `[comments] rules`, by default `CommentPolicy.RULES`, apply with
 * the conventions of `profiles/<language>/comments`. They do not apply to `[comments] exclude`, to generated files, or
 * to license notices. A suppression comment exempts the lines
 * of `CommentSuppressions` from the rules that it names, except the rules of `CommentRules`.
 */
class CommentCheck : Check {
    override val name: String = "check-comments"

    override fun check(request: CheckRequest): CheckResult {
        val table = request.config.table("comments")
        val policy = CommentPolicy.from(table)
        val problems = policy.problems(named = table.strings("rules") != null)
        return when {
            problems.isNotEmpty() -> CheckResult(failures = problems.map { row(INVALID_SETTING, it) })
            policy.languages == null -> noLanguages(request)
            else -> check(request, policy)
        }
    }

    private fun nothing(
        reason: String,
        source: String = ""
    ): CheckResult =
        CheckResult(notes = listOf(row(NOTHING_TO_CHECK, "$name checks nothing, because $reason.", source)))

    private fun noLanguages(request: CheckRequest): CheckResult =
        request.config.name?.let { nothing("[comments] languages names no language", it) }
            ?: nothing("no configuration file sets [comments] languages")

    private fun check(
        request: CheckRequest,
        policy: CommentPolicy
    ): CheckResult {
        val rules =
            try {
                CommentRules(request.root, policy)
            } catch (e: UnsafePathException) {
                return CheckResult(failures = listOf(row(UNSAFE_PATH, e.message)))
            }
        val run = Run(request, policy, rules)
        val requested = (request.target as? CheckTarget.Files)?.paths?.ifEmpty { null }
        val paths = CheckedFiles(request.root, request.config).of(requested, policy.exclude.map(::Glob))
        val issues =
            paths.flatMap { path ->
                val file = request.root.resolve(path)
                val language = if (file.isRegularFile()) Languages.of(request.root, path) else null
                val source = language?.let { SourceFile(path, it, file.readText()) }
                if (source == null) emptyList() else run.check(source)
            }
        return CheckResult(issues)
    }

    private inner class Run(
        request: CheckRequest,
        private val policy: CommentPolicy,
        private val rules: CommentRules
    ) {
        private val suppressionComment =
            // ADR-018 the checks of the convention have no rule ID, so a suppression comment names them as [comments]
            // rules does
            SuppressionComment.from(request.config, Catalog.bundled.ids + CommentPolicy.RULES)
        private val directives = policy.directivePatterns()
        private val long =
            policy.maxLineLength?.takeIf { LINE_LENGTH in policy.rules }?.let { LongCommentLines(it, rules) }

        fun check(file: SourceFile): List<Issue> {
            if (file.language.id !in policy.languages.orEmpty()) return emptyList()
            val syntax = CommentSyntax.of(file.language.id, directives)
            val groups = CommentExtractor(syntax, suppressionComment).groups(file)
            val suppressions by lazy { CommentSuppressions(file, groups, suppressionComment) }
            val checked = groups.filterNot { it.license }
            return buildList {
                checked.forEach { group -> rules.check(group)?.let { add(it.copy(path = file.path)) } }
                long?.let { lines ->
                    addAll(lines.issues(file, checked) { suppressions.covers(LINE_LENGTH, it) })
                }
                addAll(contracts(file, syntax, groups, suppressions))
            }.sortedBy { it.line ?: 0 }
        }

        private fun contracts(
            file: SourceFile,
            syntax: CommentSyntax,
            groups: List<CommentGroup>,
            suppressions: CommentSuppressions
        ): List<Issue> =
            if (CONTRACT in policy.rules) {
                Contracts(syntax).undocumented(file, groups).filterNot { (line, _) ->
                    suppressions.covers(CONTRACT, line)
                }
            } else {
                emptyList()
            }.map { (line, declaration) ->
                Issue(
                    file.path,
                    line,
                    "$declaration is part of the contract of a library, a file without a shebang that scripts " +
                        "source, but has no doc comment. Write what it expects, prints, and returns " +
                        "([comments] rules).",
                    suppressible = true,
                    kind = UNDOCUMENTED_CONTRACT
                )
            }
    }

    private companion object {
        const val CONTRACT = "contract-has-doc-comment"
        const val LINE_LENGTH = LongCommentLines.RULE
        const val UNDOCUMENTED_CONTRACT = "contract-without-doc-comment"
        const val NOTHING_TO_CHECK = "nothing-to-check"
        const val INVALID_SETTING = "invalid-setting"
        const val UNSAFE_PATH = "unsafe-path"
    }
}
