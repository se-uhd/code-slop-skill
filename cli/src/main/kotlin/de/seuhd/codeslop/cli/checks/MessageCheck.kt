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
import de.seuhd.codeslop.cli.util.hasGeneratedHeader
import de.seuhd.codeslop.cli.writing.MessageSettings
import de.seuhd.codeslop.cli.writing.Sources
import de.seuhd.codeslop.cli.writing.TextKind
import de.seuhd.codeslop.cli.writing.WritingChecks
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

/**
 * Checks the messages that the code prints or logs against the deterministic writing rules when `[writing] kinds`
 * names `message`. A message is a string literal in a call or after a command that the comment profile of its language
 * or `[messages]` in `code-slop.toml` names ([MessageSettings]). The check reads the languages of `[messages]
 * languages`, or else of `[comments] languages`, and skips test files and files with a generated header. An exemption
 * comment with the key of a rule covers its line, or the next statement and its block.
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
        val requested = (request.target as? CheckTarget.Files)?.paths?.ifEmpty { null }
        val paths = writing.files.of(requested)
        val exemptionComment =
            ExemptionComment.from(
                request.config,
                Catalog.bundled.rules
                    .map { it.id }
                    .toSet()
            )
        val violations =
            paths.flatMap { path ->
                val language = Languages.of(request.root, path, languages)
                val file = request.root.resolve(path)
                val source =
                    if (language != null && holdsMessages(path, language) && file.isRegularFile()) {
                        SourceFile(path, language, file.readText())
                    } else {
                        null
                    }
                if (source == null || hasGeneratedHeader(source.text)) {
                    emptyList()
                } else {
                    val allowances = Allowances(source, exemptionComment)
                    writing.violations(Sources.messages(source, settings), exempt = allowances::covers)
                }
            }
        return CheckResult(violations)
    }

    private fun holdsMessages(
        path: String,
        language: LanguageAdapter
    ): Boolean = language.testPatterns.none { it.containsMatchIn(path) }

    private companion object {
        const val NOTHING =
            "check-messages checks nothing, because code-slop.toml does not name a language in [messages] languages " +
                "or [comments] languages."
    }
}
