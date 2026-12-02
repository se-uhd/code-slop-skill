package de.seuhd.codeslop.cli.checks

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.lang.SourceFile
import de.seuhd.codeslop.cli.tests.Allowances
import de.seuhd.codeslop.cli.tests.Scanner
import de.seuhd.codeslop.cli.util.Git
import de.seuhd.codeslop.cli.writing.MessageSettings
import de.seuhd.codeslop.cli.writing.Sources
import de.seuhd.codeslop.cli.writing.TextKind
import de.seuhd.codeslop.cli.writing.WritingChecks
import kotlin.io.path.invariantSeparatorsPathString
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

/**
 * Checks the messages that the code prints or logs against the deterministic writing rules, in a repository whose
 * `[writing] kinds` names `message`. A message is a string literal in a call or after a command that the comment
 * profile of its language or `[messages]` of `code-slop.toml` names ([MessageSettings]). The languages are those of
 * `[messages] languages`, or of `[comments] languages`, and test files and the files that a generator marks have no
 * messages. An exemption comment with the key of a rule covers its line, or the next statement and its block.
 */
class MessageCheck : Check {
    override val name = "check-messages"

    override fun check(request: CheckRequest): CheckResult {
        val writing = WritingChecks(request.config, request.root)
        val settings = MessageSettings.of(request.config)
        val languages =
            (settings.languages ?: request.config.strings("comments.languages")).orEmpty().mapNotNull {
                Languages.byId(it)
            }
        return when {
            writing.problems.isNotEmpty() -> CheckResult(failures = writing.problems)
            settings.problems.isNotEmpty() -> CheckResult(failures = settings.problems)
            TextKind.MESSAGE !in writing.kinds -> CheckResult()
            languages.isEmpty() -> CheckResult(notes = listOf(NOTHING))
            else -> check(request, writing, settings, languages)
        }
    }

    private fun check(
        request: CheckRequest,
        writing: WritingChecks,
        settings: MessageSettings,
        languages: List<LanguageAdapter>
    ): CheckResult {
        val requested = (request.target as? CheckTarget.Files)?.paths.orEmpty()
        val paths =
            if (requested.isEmpty()) {
                Git.paths(request.root, "ls-files", "-z", "--cached", "--others", "--exclude-standard").orEmpty()
            } else {
                requested.map {
                    (
                        if (it.isAbsolute) {
                            request.root.relativize(
                                it
                            )
                        } else {
                            it
                        }
                    ).normalize().invariantSeparatorsPathString
                }
            }
        val exemptionComment =
            ExemptionComment.from(
                request.config,
                Catalog.bundled.rules
                    .map { it.id }
                    .toSet()
            )
        val violations =
            paths.sorted().flatMap { path ->
                val language = Languages.of(request.root, path, languages)
                val file = request.root.resolve(path)
                val source =
                    if (language != null && message(path, language, writing) && file.isRegularFile()) {
                        SourceFile(path, language, file.readText())
                    } else {
                        null
                    }
                if (source == null || Scanner.generated(source.text)) {
                    emptyList()
                } else {
                    val allowances = Allowances(source, exemptionComment)
                    writing.violations(Sources.messages(source, settings), exempt = allowances::covers)
                }
            }
        return CheckResult(violations)
    }

    private fun message(
        path: String,
        language: LanguageAdapter,
        writing: WritingChecks
    ): Boolean = language.testPatterns.none { it.containsMatchIn(path) } && writing.applies(TextKind.MESSAGE, path)

    private companion object {
        const val NOTHING =
            "check-messages checks nothing, because code-slop.toml names no languages in [messages] languages or " +
                "[comments] languages."
    }
}
