package de.seuhd.codeslop.cli.checks

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.check.AvoidedWords
import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.CheckedFiles
import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.checks.comments.CommentExemptions
import de.seuhd.codeslop.cli.checks.comments.CommentExtractor
import de.seuhd.codeslop.cli.checks.comments.CommentGroup
import de.seuhd.codeslop.cli.checks.comments.CommentPolicy
import de.seuhd.codeslop.cli.checks.comments.CommentRules
import de.seuhd.codeslop.cli.checks.comments.CommentSyntax
import de.seuhd.codeslop.cli.checks.comments.Contracts
import de.seuhd.codeslop.cli.checks.comments.LongCommentLines
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.Scanner
import de.seuhd.codeslop.cli.util.Glob
import de.seuhd.codeslop.cli.util.UnsafePathException
import de.seuhd.codeslop.cli.writing.Sources
import de.seuhd.codeslop.cli.writing.TextKind
import de.seuhd.codeslop.cli.writing.WritingChecks
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

/**
 * Checks the comments of the files that [CheckedFiles] chooses among the files of the request or of the repository.
 * The comment rules of `[comments] rules`, by default those of `CommentPolicy.RULES`, apply in the languages of
 * `[comments] languages`, with the conventions of `profiles/<language>/comments`, also to the programs of other
 * languages in such a file. The writing rules apply in every language when `[writing] kinds` names `comment`.
 * `[comments] exclude`, a generated file, and a license notice stay out of both. An exemption comment exempts the lines
 * of `CommentExemptions` from the rules that it names, except those of `CommentRules`.
 */
class CommentCheck : Check {
    override val name = "check-comments"

    override fun check(request: CheckRequest): CheckResult {
        val table = request.config.table("comments")
        val policy = CommentPolicy.from(table).withDrafts(request.drafts)
        val problems = policy.problems(named = table.strings("rules") != null)
        val writing = WritingChecks(request.config, request.root)
        return when {
            writing.problems.isNotEmpty() -> CheckResult(failures = writing.problems)
            problems.isNotEmpty() -> CheckResult(failures = problems)
            policy.languages == null && TextKind.COMMENT !in writing.kinds -> CheckResult(notes = listOf(NOTHING))
            else -> check(request, policy)
        }
    }

    private fun check(
        request: CheckRequest,
        policy: CommentPolicy
    ): CheckResult {
        val rules =
            try {
                CommentRules(request.root, policy)
            } catch (e: UnsafePathException) {
                return CheckResult(failures = listOf(e.message.orEmpty()))
            }
        val run = Run(request, policy, rules)
        val requested = (request.target as? CheckTarget.Files)?.paths?.ifEmpty { null }
        val paths = CheckedFiles(request.root, request.config).of(requested, policy.exclude.map(::Glob))
        val violations =
            paths.flatMap { path ->
                val file = request.root.resolve(path)
                val language = if (file.isRegularFile()) Languages.of(request.root, path) else null
                val source = language?.let { SourceFile(path, it, file.readText()) }
                if (source == null || Scanner.generated(source.text)) emptyList() else run.check(source)
            }
        return CheckResult(violations)
    }

    private inner class Run(
        request: CheckRequest,
        private val policy: CommentPolicy,
        private val rules: CommentRules
    ) {
        private val exemptionComment =
            ExemptionComment.from(
                request.config,
                Catalog.bundled.rules
                    .map { it.id }
                    .toSet()
            )
        private val words =
            AvoidedWords.forRepository(request.config, request.root).takeIf { AVOIDED_WORDS in policy.rules }
                ?: AvoidedWords(emptyMap())
        private val writing = WritingChecks(request.config, request.root)
        private val directives = policy.directivePatterns()
        private val long =
            policy.maxLineLength?.takeIf { LINE_LENGTH in policy.rules }?.let { LongCommentLines(it, rules) }
        private val writingBesideAvoidedWords by lazy {
            WritingChecks(request.config, request.root, vocabularyKinds = setOf(TextKind.COMMENT))
        }

        fun check(file: SourceFile): List<Violation> {
            val commented = file.language.id in policy.languages.orEmpty()
            val prose = if (commented && AVOIDED_WORDS in policy.rules) writingBesideAvoidedWords else writing
            val syntax = CommentSyntax.of(file.language.id, directives)
            val groups =
                CommentExtractor(syntax, exemptionComment) { CommentSyntax.of(it.id, directives) }.groups(file)
            val allowances by lazy { CommentExemptions(file, groups, exemptionComment) }
            val own =
                if (commented) {
                    val checked = groups.filterNot { it.license }
                    buildList {
                        checked.forEach { group ->
                            rules.check(group)?.let { add(Violation(file.path, group.line, it)) }
                            if (!words.isEmpty) addAll(vocabulary(file, group, words, allowances))
                        }
                        long?.let { lines ->
                            addAll(lines.violations(file, checked) { allowances.covers(LINE_LENGTH, it) })
                        }
                        addAll(contracts(file, syntax, groups, allowances))
                    }
                } else {
                    emptyList()
                }
            val written =
                if (TextKind.COMMENT in prose.kinds) {
                    prose.violations(Sources.comments(file.path, groups), exempt = allowances::covers)
                } else {
                    emptyList()
                }
            return (own + written).sortedBy { it.line ?: 0 }
        }

        private fun contracts(
            file: SourceFile,
            syntax: CommentSyntax,
            groups: List<CommentGroup>,
            allowances: CommentExemptions
        ): List<Violation> =
            if (CONTRACT in policy.rules) {
                Contracts(syntax).undocumented(file, groups).filterNot { (line, _) ->
                    allowances.covers(CONTRACT, line)
                }
            } else {
                emptyList()
            }.map { (line, declaration) ->
                Violation(
                    file.path,
                    line,
                    "$declaration is a contract of a library, a file without a shebang that scripts source, and it " +
                        "has no doc comment. Write what it expects, prints, and returns ($CONTRACT)."
                )
            }
    }

    private fun vocabulary(
        file: SourceFile,
        group: CommentGroup,
        words: AvoidedWords,
        allowances: CommentExemptions
    ): List<Violation> =
        group.lines
            .withIndex()
            .filterNot { (index, _) ->
                group.directives[index] || group.code[index] || allowances.covers(AVOIDED_WORDS, group.textLines[index])
            }.flatMap { (index, line) ->
                words.find(line).map {
                    Violation(
                        file.path,
                        group.textLines[index],
                        "the comment uses \"${it.word}\", which the repository avoids. Use instead: " +
                            "${it.instead} (no-avoided-words-in-comments)."
                    )
                }
            }

    private companion object {
        const val AVOIDED_WORDS = "no-avoided-words-in-comments"
        const val CONTRACT = "contract-has-doc-comment"
        const val LINE_LENGTH = LongCommentLines.RULE
        const val NOTHING =
            "check-comments checks nothing, because code-slop.toml names no languages in [comments] languages and no " +
                "comment in [writing] kinds."
    }
}
