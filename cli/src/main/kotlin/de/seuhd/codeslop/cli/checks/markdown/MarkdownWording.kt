package de.seuhd.codeslop.cli.checks.markdown

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.check.AvoidedWords
import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.vendor.Layout
import de.seuhd.codeslop.cli.writing.Instructions
import de.seuhd.codeslop.cli.writing.Sources
import de.seuhd.codeslop.cli.writing.TextKind
import de.seuhd.codeslop.cli.writing.WritingChecks
import de.seuhd.codeslop.cli.writing.detectors.TitleCaseDetector
import java.nio.file.Path

/**
 * The wording of the Markdown files of `check-markdown`. [AVOIDED_WORDS] refuses the words of
 * `AvoidedWords.forRepository` outside the front matter and the code blocks. The writing rules of `[writing] kinds`
 * apply too, each outside the lines of `<!-- code-slop: allow <key> <reason> -->`: those of `doc` to every file, and
 * those of `instruction` to the files of [Instructions] besides. The glossary of `[vocabulary] glossary` defines the
 * words of its table of vocabulary to avoid, so [AVOIDED_WORDS] leaves them to it in its own text. Neither rule applies
 * to the copies that `vendor` manages, which code-slop checks in its own repository.
 */
class MarkdownWording(
    private val config: Config,
    private val root: Path
) {
    /**
     * The violations of `no-avoided-words-in-markdown` and of the writing rules in [files], the lines of each Markdown
     * file by its path.
     */
    fun violations(files: Map<String, List<String>>): List<Violation> {
        val layout = Layout(config.table("vendor"), Resources.bundled(), "")
        val checked = files.filterKeys { !layout.manages(it) }
        val words = AvoidedWords.forRepository(config, root)
        val writing = WritingChecks(config, root, vocabularyKinds = setOf(TextKind.DOC, TextKind.INSTRUCTION))
        if (words.isEmpty && TextKind.DOC !in writing.kinds &&
            TextKind.INSTRUCTION !in writing.kinds
        ) {
            return emptyList()
        }
        val exemptionComment =
            ExemptionComment.from(
                config,
                Catalog.bundled.rules
                    .map { it.id }
                    .toSet()
            )
        val exemptions = checked.mapValues { (_, lines) -> MarkdownExemptions(lines, exemptionComment) }
        val glossary = AvoidedWords.glossaryWords(config, root)
        return vocabulary(checked, exemptions, words, glossary) + prose(checked, exemptions, writing)
    }

    private fun vocabulary(
        files: Map<String, List<String>>,
        exemptions: Map<String, MarkdownExemptions>,
        words: AvoidedWords,
        glossary: Pair<String, Set<String>>?
    ): List<Violation> =
        exemptions.toSortedMap().flatMap { (path, exemption) ->
            val text =
                MarkdownLines(
                    files.getValue(path)
                ).text(indented = true).filterNot { exemption.covers(AVOIDED_WORDS, it.first) }
            val own = glossary?.takeIf { it.first == path }?.second.orEmpty()
            exemption.invalid.map { (index, message) -> Violation(path, index + 1, message) } +
                text.flatMap { (index, line) ->
                    words.find(line).filter { it.word.lowercase() !in own }.map {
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
        val documents = files.toSortedMap().mapValues { (path, lines) -> Sources.markdown(path, lines) }
        val properNouns = TitleCaseDetector.properNouns(documents.values.flatten())
        return documents.flatMap { (path, blocks) ->
            val passages =
                blocks.takeIf { writing.applies(TextKind.DOC, path) }.orEmpty() +
                    blocks
                        .takeIf { Instructions.covers(path) && writing.applies(TextKind.INSTRUCTION, path) }
                        .orEmpty()
                        .map { it.copy(kind = TextKind.INSTRUCTION) }
            writing.violations(passages, properNouns = properNouns) { rule, line ->
                exemptions.getValue(path).covers(rule, line - 1)
            }
        }
    }

    private companion object {
        const val AVOIDED_WORDS = "no-avoided-words-in-markdown"
    }
}
