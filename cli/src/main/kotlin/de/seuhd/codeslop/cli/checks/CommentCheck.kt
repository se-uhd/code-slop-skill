package de.seuhd.codeslop.cli.checks

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.catalog.Profile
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
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.util.Glob
import de.seuhd.codeslop.cli.util.UnsafePathException
import de.seuhd.codeslop.cli.writing.Sources
import de.seuhd.codeslop.cli.writing.TextKind
import de.seuhd.codeslop.cli.writing.WritingChecks
import java.nio.file.Path
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

/**
 * Checks the comments of each code file in a language of `[comments] languages` against the rules of
 * `[comments] rules`, CM1 to CM3 and CM13 by default, with the conventions of `profiles/<language>/comments`. Without
 * files, it checks every file that Git tracks or would track, and without languages nothing. A line that holds only an
 * exemption comment of the test scanner is no comment text. The catalog gives CM1 to CM3 exemptions of their own, so
 * an exemption comment exempts none of them. CM13 refuses the words of `AvoidedWords.forRepository`, and the writing
 * rules of `[writing] kinds` apply as well, each outside the lines that an exemption comment with its ID covers.
 */
class CommentCheck : Check {
    override val name = "check-comments"

    override fun check(request: CheckRequest): CheckResult {
        val policy = CommentPolicy.from(request.config.table("comments")).withDrafts(request.drafts)
        val unknown = policy.rules - CommentPolicy.RULES
        val problems = WritingChecks(request.config, request.root).problems
        return when {
            problems.isNotEmpty() -> CheckResult(failures = problems)
            unknown.isNotEmpty() -> CheckResult(failures = listOf("[comments] rules names the unknown rules $unknown."))
            policy.languages == null -> CheckResult(notes = listOf(NO_LANGUAGES))
            else -> check(request, policy)
        }
    }

    private fun check(
        request: CheckRequest,
        policy: CommentPolicy
    ): CheckResult {
        val exemptionComment =
            ExemptionComment.from(
                request.config,
                Catalog.bundled.rules
                    .map { it.id }
                    .toSet()
            )
        val words =
            AvoidedWords.forRepository(request.config, request.root).takeIf { CM13 in policy.rules }
                ?: AvoidedWords(emptyMap())
        val writing =
            WritingChecks(
                request.config,
                request.root,
                vocabularyKinds = setOfNotNull(TextKind.COMMENT.takeIf { CM13 in policy.rules })
            )
        val rules =
            try {
                CommentRules(request.root, policy)
            } catch (e: UnsafePathException) {
                return CheckResult(failures = listOf(e.message.orEmpty()))
            }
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
                requested.map { relative(request.root, it) }
            }
        val violations =
            paths.sorted().flatMap { path ->
                val file = request.root.resolve(path)
                val language = if (file.isRegularFile()) language(path, file, policy) else null
                if (language == null) {
                    emptyList()
                } else {
                    check(SourceFile(path, language, file.readText()), rules, exemptionComment, words, writing)
                }
            }
        return CheckResult(violations)
    }

    private fun check(
        file: SourceFile,
        rules: CommentRules,
        exemptionComment: ExemptionComment,
        words: AvoidedWords,
        writing: WritingChecks
    ): List<Violation> {
        val groups = CommentExtractor(syntax(file.language.id), exemptionComment).groups(file)
        val allowances by lazy { CommentExemptions(file, groups, exemptionComment) }
        val own =
            groups.flatMap { group ->
                listOfNotNull(rules.check(group)?.let { Violation(file.path, group.line, it) }) +
                    if (words.isEmpty) emptyList() else vocabulary(file, group, words, allowances)
            }
        val prose =
            if (writing.applies(TextKind.COMMENT, file.path)) {
                writing.violations(Sources.comments(file.path, groups), exempt = allowances::covers)
            } else {
                emptyList()
            }
        return (own + prose).sortedBy { it.line ?: 0 }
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
                group.directives[index] || group.code[index] || allowances.covers(CM13, group.textLine + index)
            }.flatMap { (index, line) ->
                words.find(line).map {
                    Violation(
                        file.path,
                        group.textLine + index,
                        "the comment uses \"${it.word}\", which the repository avoids. Use instead: " +
                            "${it.instead} (CM13)."
                    )
                }
            }

    private fun language(
        path: String,
        file: Path,
        policy: CommentPolicy
    ): LanguageAdapter? {
        val byExtension = Languages.of(path)
        val language =
            when {
                byExtension != null -> byExtension
                path.substringAfterLast('/').contains('.') -> null
                else -> shebang(file.toFile().useLines { it.firstOrNull() }.orEmpty())
            }
        return language?.takeIf { it.id in policy.languages.orEmpty() }
    }

    private fun shebang(line: String): LanguageAdapter? =
        when {
            !line.startsWith("#!") -> null
            PYTHON.containsMatchIn(line) -> Languages.byId("python")
            SHELL.containsMatchIn(line) -> Languages.byId("shell")
            else -> null
        }

    private fun syntax(language: String): CommentSyntax =
        Profile.bundled
            .firstOrNull { it.id == "$language/comments" }
            ?.config
            ?.let(CommentSyntax::from)
            ?: CommentSyntax.NONE

    private fun relative(
        root: Path,
        path: Path
    ): String = (if (path.isAbsolute) root.relativize(path) else path).normalize().invariantSeparatorsPathString

    private companion object {
        const val CM13 = "CM13"
        const val NO_LANGUAGES =
            "check-comments checks nothing, because code-slop.toml names no languages in [comments] languages."
        private val PYTHON = Regex("""\bpython""")
        private val SHELL = Regex("""\b(sh|bash|zsh)\b""")
    }
}
