package de.seuhd.codeslop.cli.checks

import de.seuhd.codeslop.cli.check.Check
import de.seuhd.codeslop.cli.check.CheckRequest
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.check.CheckTarget
import de.seuhd.codeslop.cli.check.Issue
import de.seuhd.codeslop.cli.check.row
import de.seuhd.codeslop.cli.checks.markdown.MarkdownFiles
import de.seuhd.codeslop.cli.checks.markdown.MarkdownLines
import de.seuhd.codeslop.cli.checks.markdown.MarkdownRules
import de.seuhd.codeslop.cli.config.ConfigException
import de.seuhd.codeslop.cli.util.RepositoryPaths
import de.seuhd.codeslop.cli.util.UnsafePathException
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

/**
 * Checks the changelog and the architecture decision records among the Markdown files of [MarkdownFiles] against
 * [MarkdownRules]. Given files, it reports their findings, the findings of the folder of a given file, such as the
 * numbers of its records, and the findings of every record when the template is among the files. Vale checks the word
 * limits of the Markdown files, and markdownlint the length of their lines.
 */
class MarkdownCheck : Check {
    override val name = "check-markdown"

    override fun check(request: CheckRequest): CheckResult =
        try {
            val problems = MarkdownFiles.problems(request.config.table("markdown"))
            if (problems.isEmpty()) checkFiles(request) else failure(INVALID_SETTING, problems)
        } catch (e: UnsafePathException) {
            failure(UNSAFE_PATH, listOf(e.message))
        } catch (e: ConfigException) {
            failure(e.kind, listOf(e.message))
        }

    private fun checkFiles(request: CheckRequest): CheckResult {
        val rules = MarkdownRules.of(request.root, request.config)
        val paths = MarkdownFiles.of(request.root, request.config.table("markdown"))
        val read = (rules.files(paths) + listOfNotNull(rules.adr?.template)).distinct()
        val files = read.associateWith { MarkdownLines.split(request.root.resolve(it).readText()) }
        val requested =
            (request.target as? CheckTarget.Files)?.paths.orEmpty().map { RepositoryPaths.relative(request.root, it) }
        val issues =
            rules.check(files).filter { issue ->
                requested.isEmpty() ||
                    issue.path in requested ||
                    requested.any { it.startsWith(issue.path + "/") } ||
                    rules.adr?.let { it.template in requested && it.isRecord(issue.path) } == true
            }
        return CheckResult(issues + listOfNotNull(missingChangelog(request, rules)))
    }

    // ADR-021 keep-a-changelog is enabled by default and needs a changelog, which a check of the whole repository with
    // a configuration file looks for
    private fun missingChangelog(
        request: CheckRequest,
        rules: MarkdownRules
    ): Issue? {
        val whole = (request.target as? CheckTarget.Files)?.paths?.isEmpty() == true
        val missing = !request.root.resolve(MarkdownRules.CHANGELOG).isRegularFile()
        return Issue(MarkdownRules.CHANGELOG, null, MISSING_CHANGELOG, kind = MISSING_CHANGELOG_KIND).takeIf {
            whole && missing && rules.changelog != null && request.config.source != null
        }
    }

    private companion object {
        const val MISSING_CHANGELOG =
            "The repository has no changelog. Add it in the format of Keep a Changelog, or turn the rule off with " +
                "enabled = false and a reason in [rules.keep-a-changelog]."
        const val MISSING_CHANGELOG_KIND = "missing-changelog"
        const val INVALID_SETTING = "invalid-setting"
        const val UNSAFE_PATH = "unsafe-path"
    }
}

private fun failure(
    kind: String,
    messages: List<String>
): CheckResult = CheckResult(failures = messages.map { row(kind, it) })
