package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.check.AvoidedWords
import de.seuhd.codeslop.cli.check.ExemptionComment
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.checks.markdown.MarkdownExemptions
import de.seuhd.codeslop.cli.checks.markdown.MarkdownLines
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.config.Toml
import de.seuhd.codeslop.cli.hook.SessionText
import de.seuhd.codeslop.cli.hook.Text
import de.seuhd.codeslop.cli.hook.TextFindings
import de.seuhd.codeslop.cli.hook.TextRules
import java.nio.file.Path

/**
 * The writing rules for the texts that the hooks check outside of the files of a repository (`TextRules`). Each text
 * gets the rules of its kind, such as `post` or `brief`, and the words that the repository avoids (W4) as notes. The
 * rules that refuse a text of a kind are those of `hooks/texts.toml` of the plugin, and every other finding is a note.
 * An exemption comment in an HTML comment exempts a line or a block, and `allow-file` outside of code every text of
 * the call.
 */
class WritingTexts(
    private val catalog: Catalog = Catalog.bundled,
    private val plugin: Resources = Resources.bundled()
) : TextRules {
    private val blocking: Map<String, Set<String>> by lazy {
        val table = Config(Toml.parse(plugin.read("hooks/texts.toml")))
        SessionText.entries.associate { it.key to table.strings("${it.key}.blocking").orEmpty().toSet() }
    }

    override fun check(
        root: Path,
        config: Config,
        kind: SessionText,
        texts: List<Text>
    ): TextFindings {
        val checks = WritingChecks(config, root, catalog)
        if (checks.problems.isNotEmpty()) return TextFindings(failures = checks.problems)
        val rules = WritingRule.of(catalog)
        val exemptionComment = ExemptionComment.from(config, rules.map { it.id }.toSet())
        val exemptions =
            texts.filter { it.markdown }.associate {
                it.label to
                    MarkdownExemptions(outsideCode(it.body), exemptionComment)
            }
        val everywhere =
            texts
                .filter { it.markdown }
                .flatMap {
                    allowedFiles(
                        outsideCode(it.body),
                        exemptionComment
                    )
                }.toSet()
        val found =
            texts
                .flatMap { text ->
                    val passages = passages(kind, text)
                    checks.violations(passages) + vocabulary(root, config, rules, passages)
                }.distinct()
                .filterNot { violation ->
                    val rule = rule(violation)
                    rule in everywhere ||
                        (rule != null && exemptions[violation.path]?.covers(rule, (violation.line ?: 1) - 1) == true)
                }
        val (block, notes) = found.partition { rule(it) in blocking[kind.key].orEmpty() }
        return TextFindings(block, notes)
    }

    private fun vocabulary(
        root: Path,
        config: Config,
        rules: List<WritingRule>,
        passages: List<Passage>
    ): List<Violation> {
        val rule =
            rules.firstOrNull { it.detector == "vocabulary" }?.takeIf {
                config.bool("writing.rules.${it.id}.enabled") != false
            }
        val detector = rule?.let { WritingDetectors.byName(it.detector) }
        val context = WritingContext(AvoidedWords.forRepository(config, root))
        return if (rule == null || detector == null) {
            emptyList()
        } else {
            detector.find(rule, passages.filter { it.kind in rule.kinds }, context).map {
                Violation(it.path, it.line, it.message)
            }
        }
    }

    private fun allowedFiles(
        lines: List<String>,
        exemptionComment: ExemptionComment
    ): List<String> =
        COMMENT
            .findAll(lines.joinToString("\n") { it.replace(CODE_SPAN, "") })
            .flatMap { comment ->
                (exemptionComment.parse(comment.groupValues[1].trim()) as? ExemptionComment.Allow)
                    ?.takeIf { it.file }
                    ?.rules
                    .orEmpty()
            }.toList()

    private fun outsideCode(body: String): List<String> {
        val lines = MarkdownLines.split(body)
        val prose = MarkdownLines(lines).text().toMap()
        return lines.indices.map { prose[it] ?: CODE_LINE }
    }

    companion object {
        private const val CODE_LINE = "\u0000"
        private val COMMENT = Regex("""<!--(.*?)-->""")
        private val CODE_SPAN = Regex("""`[^`]*`""")
        private val RULE = Regex("""\((W\d+):""")

        /** The passages of [text] in the kind of [kind]: Markdown blocks, or one line for a title. */
        fun passages(
            kind: SessionText,
            text: Text
        ): List<Passage> {
            val textKind = TextKind.of(kind.key) ?: TextKind.DOC
            val blocks =
                if (text.markdown) {
                    Sources.markdown(text.label, MarkdownLines.split(text.body))
                } else {
                    listOf(Passage(textKind, text.label, 1, listOf(text.body)))
                }
            return blocks.map { it.copy(kind = textKind) }
        }

        /** The ID of the writing rule that [violation] names at its end, such as `W1`. */
        fun rule(violation: Violation): String? =
            RULE
                .findAll(violation.message)
                .lastOrNull()
                ?.groupValues
                ?.get(1)
    }
}
