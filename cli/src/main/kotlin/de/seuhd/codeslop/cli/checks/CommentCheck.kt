package de.seuhd.codeslop.cli.checks

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.check.AvoidedWords
import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.checks.comments.CommentExemptions
import de.seuhd.codeslop.cli.checks.comments.CommentExtractor
import de.seuhd.codeslop.cli.checks.comments.CommentGroup
import de.seuhd.codeslop.cli.checks.comments.CommentPolicy
import de.seuhd.codeslop.cli.checks.comments.CommentRules
import de.seuhd.codeslop.cli.checks.comments.CommentSyntax
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.Scanner
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.Glob
import de.seuhd.codeslop.cli.util.RepositoryPaths
import de.seuhd.codeslop.cli.util.UnsafePathException
import de.seuhd.codeslop.cli.writing.Sources
import de.seuhd.codeslop.cli.writing.TextKind
import de.seuhd.codeslop.cli.writing.WritingChecks
import java.nio.file.Path
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

/**
 * Checks the comments of the code files that Git tracks or would track, or of the files of the request. The comment
 * rules of `[comments] rules`, by default those of `CommentPolicy.RULES`, apply in the languages of
 * `[comments] languages`, with the conventions of `profiles/<language>/comments`. The writing rules apply in every
 * language when `[writing] kinds` names `comment`. `[comments] exclude`, a generated file, and a license notice stay
 * out of both. An exemption comment exempts the lines of `CommentExemptions` from the rules that it names, except those
 * of `CommentRules`.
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
        val excluded = policy.exclude.map(::Glob)
        val requested = (request.target as? CheckTarget.Files)?.paths.orEmpty()
        val paths =
            if (requested.isEmpty()) {
                Git
                    .run(request.root, "ls-files", "-z", "--cached", "--others", "--exclude-standard")
                    ?.split('\u0000')
                    ?.filter { it.isNotEmpty() && excluded.none { glob -> glob.matches(it) } }
                    .orEmpty()
            } else {
                requested.map { RepositoryPaths.relative(request.root, it) }
            }
        val violations =
            paths.sorted().flatMap { path ->
                val file = request.root.resolve(path)
                val language = if (file.isRegularFile()) language(path, file) else null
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
        private val writingBesideAvoidedWords by lazy {
            WritingChecks(request.config, request.root, vocabularyKinds = setOf(TextKind.COMMENT))
        }

        fun check(file: SourceFile): List<Violation> {
            val commented = file.language.id in policy.languages.orEmpty()
            val prose = if (commented && AVOIDED_WORDS in policy.rules) writingBesideAvoidedWords else writing
            val groups = CommentExtractor(CommentSyntax.of(file.language.id, directives), exemptionComment).groups(file)
            val allowances by lazy { CommentExemptions(file, groups, exemptionComment) }
            val own =
                if (commented) {
                    groups.filterNot { it.license }.flatMap { group ->
                        listOfNotNull(rules.check(group)?.let { Violation(file.path, group.line, it) }) +
                            if (words.isEmpty) emptyList() else vocabulary(file, group, words, allowances)
                    }
                } else {
                    emptyList()
                }
            val written =
                if (prose.applies(TextKind.COMMENT, file.path)) {
                    prose.violations(Sources.comments(file.path, groups), exempt = allowances::covers)
                } else {
                    emptyList()
                }
            return (own + written).sortedBy { it.line ?: 0 }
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
                group.directives[index] || group.code[index] || allowances.covers(AVOIDED_WORDS, group.textLine + index)
            }.flatMap { (index, line) ->
                words.find(line).map {
                    Violation(
                        file.path,
                        group.textLine + index,
                        "the comment uses \"${it.word}\", which the repository avoids. Use instead: " +
                            "${it.instead} (no-avoided-words-in-comments)."
                    )
                }
            }

    private fun language(
        path: String,
        file: Path
    ): LanguageAdapter? {
        val byExtension = Languages.of(path)
        return when {
            byExtension != null -> byExtension
            path.substringAfterLast('/').contains('.') -> null
            else -> Languages.ofShebang(file.toFile().useLines { it.firstOrNull() }.orEmpty())
        }
    }

    private companion object {
        const val AVOIDED_WORDS = "no-avoided-words-in-comments"
        const val NOTHING =
            "check-comments checks nothing, because code-slop.toml names no languages in [comments] languages and no " +
                "comment in [writing] kinds."
    }
}
