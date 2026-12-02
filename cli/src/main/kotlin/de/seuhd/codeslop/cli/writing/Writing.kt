package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.catalog.Detection
import de.seuhd.codeslop.cli.catalog.Resources
import de.seuhd.codeslop.cli.check.AvoidedWords
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.glossary.Glossary
import de.seuhd.codeslop.cli.lang.LanguageAdapter
import de.seuhd.codeslop.cli.lang.Languages
import de.seuhd.codeslop.cli.util.Glob
import de.seuhd.codeslop.cli.util.RepositoryPaths
import de.seuhd.codeslop.cli.vendor.Layout
import java.nio.file.Path
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

/**
 * What the detectors know of the repository: the words that it and its glossary avoid, and a maximum length of a
 * sentence that `[writing] max-sentence-words` sets instead of the one of the rule.
 */
data class WritingContext(
    val vocabulary: AvoidedWords = AvoidedWords(emptyMap()),
    val maxSentenceWords: Int? = null,
    /** The words that the Markdown files of the repository write with a capital in the middle of a sentence. */
    val properNouns: Set<String> = emptySet(),
    /**
     * The kinds of text whose avoided words a check outside the writing rules fails, such as
     * `no-avoided-words-in-comments` for comments.
     */
    val vocabularyKinds: Set<TextKind> = emptySet(),
    /** The terms and variants of the glossary of the repository, which define the abbreviations among them. */
    val glossary: Set<String> = emptySet(),
    /** The keys of the rules of a convention that the repository follows, from `[writing] conventions`. */
    val conventions: Set<String> = emptySet()
) {
    companion object {
        private const val GLOSSARY = "GLOSSARY.md"

        /**
         * The context of the repository at [root] with [config]: its avoided words, the maximum and the conventions of
         * `[writing]`, and the names of the glossary of `[vocabulary] glossary`, or of `GLOSSARY.md` without that key.
         */
        fun of(
            config: Config,
            root: Path?,
            vocabularyKinds: Set<TextKind> = emptySet()
        ): WritingContext {
            val path = config.string("vocabulary.glossary") ?: GLOSSARY
            val file = root?.let { RepositoryPaths.resolve(it, path, "[vocabulary] glossary") }
            val glossary =
                file
                    ?.takeIf { it.isRegularFile() }
                    ?.let { Glossary(path, it.readText()) }
                    ?.concepts
                    .orEmpty()
            val table = config.table("writing")
            return WritingContext(
                AvoidedWords.forRepository(config, root),
                WritingSettings.maxSentenceWords(table),
                vocabularyKinds = vocabularyKinds,
                glossary = glossary.flatMap { it.names }.toSet(),
                conventions = table.strings("conventions").orEmpty().toSet()
            )
        }
    }
}

/** The rules of the writing catalog, applied by their detectors to the passages of one file or one commit. */
class Writing(
    private val rules: List<WritingRule>,
    private val context: WritingContext = WritingContext(),
    private val detectors: List<WritingDetector> = WritingDetectors.all
) {
    private val positions = rules.associate { it.id to it.position }

    /** The order of findings: by path, by line, and by the position of the rule in the catalog. */
    val order: Comparator<WritingFinding> =
        compareBy({ it.path }, { it.line }, { positions.getValue(it.rule) })

    /**
     * The findings in [passages] of the rules of [detections], outside the lines in another language than English. A
     * candidate counts only with [Detection.HEURISTIC], also a finding of a convention that the repository does not
     * follow. A word that the repository avoids gives way where its own check fails.
     */
    fun findings(
        passages: List<Passage>,
        detections: Set<Detection> = setOf(Detection.DETERMINISTIC),
        properNouns: Set<String> = emptySet()
    ): List<WritingFinding> {
        val vocabularyKinds =
            context.vocabularyKinds +
                rules
                    .filter { it.detector == VOCABULARY && it.detection == Detection.DETERMINISTIC }
                    .flatMap { it.kinds - it.candidateKinds }
        val context =
            context.copy(properNouns = properNouns.ifEmpty { context.properNouns }, vocabularyKinds = vocabularyKinds)
        val others = passages.flatMap { passage -> passage.otherLines.map { passage.path to it } }.toSet()
        val kinds = passages.map { it.kind }.toSet()
        return rules
            .asSequence()
            .filter { it.detection in detections && it.kinds.any(kinds::contains) }
            .flatMap { rule ->
                val detector = detectors.firstOrNull { it.name == rule.detector }
                val found = detector?.find(rule, passages.filter { it.kind in rule.kinds }, context).orEmpty()
                if (rule.convention == null || rule.id in context.conventions) {
                    found
                } else {
                    found.map { it.copy(candidate = true) }
                }
            }.filter { (!it.candidate || Detection.HEURISTIC in detections) && (it.path to it.line) !in others }
            .distinct()
            .sortedWith(order)
            .toList()
    }

    private companion object {
        const val VOCABULARY = "vocabulary"
    }
}

/**
 * The deterministic writing rules that a check applies to its kind of text, after `[writing]` of `code-slop.toml`:
 * `kinds` per kind of text, `exclude` with a reason, `max-sentence-words` above the maximum of
 * `sentence-within-word-limit` with a reason, and `conventions` for the rules of a convention that the repository
 * follows. `[writing.rules.<key>]` turns a rule off with `enabled = false` and a `reason` of at least two words. The
 * files that `vendor` manages are copies, test data is data, and nobody writes a generated file, so all of them keep
 * their wording, in the checks as in [WritingReport].
 */
class WritingChecks(
    config: Config,
    private val root: Path?,
    catalog: Catalog = Catalog.bundled,
    /** The kinds of text whose avoided words the check fails besides the writing rules, as in [WritingContext]. */
    vocabularyKinds: Set<TextKind> = emptySet()
) {
    private val table = config.table("writing")
    val kinds: Set<TextKind> =
        table
            .strings("kinds")
            .orEmpty()
            .mapNotNull(TextKind::of)
            .toSet()

    /** The entries of `[writing] exclude`, which the rules leave out with a reason. */
    val exclusions: List<WritingExclusion> = WritingExclusion.of(table)
    private val fixtures =
        listOf("**/fixtures/**", "**/__fixtures__/**", "**/testdata/**", "**/test/resources/**").map(::Glob)
    private val generated = mutableMapOf<LanguageAdapter, List<Glob>>()
    private val layout = Layout(config.table("vendor"), Resources.bundled(), "")
    private val rules = WritingRule.of(catalog)
    private val disabled: Map<String, Config> =
        table.table("rules").values.keys.associateWith { table.table("rules").table(it) }.filterValues {
            it.bool("enabled") == false
        }

    private val context = WritingContext.of(config, root, vocabularyKinds)

    /**
     * The problems of the configuration: an unknown kind, an unknown rule, a rule turned off without a reason, or a
     * convention that names no rule of a convention.
     */
    val problems: List<String> =
        buildList {
            addAll(
                table.strings("kinds").orEmpty().filter { TextKind.of(it) == null }.map {
                    "[writing] kinds names \"$it\", which is none of ${TextKind.entries.joinToString(
                        ", "
                    ) { kind -> kind.key }}."
                }
            )
            addAll(
                table.table("rules").values.keys.filter { id -> rules.none { it.id == id } }.map {
                    "[writing.rules.$it] names no rule of the writing catalog."
                }
            )
            addAll(
                disabled
                    .filterValues {
                        (
                            it
                                .string("reason")
                                ?.trim()
                                ?.split(Regex("\\s+"))
                                ?.size ?: 0
                        ) < MIN_REASON_WORDS
                    }.keys
                    .map { "[writing.rules.$it] turns the rule off and needs a reason of at least two words." }
            )
            addAll(
                context.conventions.filter { id -> rules.none { it.id == id && it.convention != null } }.map {
                    "[writing] conventions names $it, which is no rule of a convention, such as sentence-case-headings."
                }
            )
            addAll(WritingExclusion.problems(table))
            addAll(
                WritingSettings.problems(
                    table,
                    rules.firstOrNull { it.detector == SENTENCE_LENGTH }?.maxWords ?: Int.MAX_VALUE
                )
            )
        }

    private val writing = Writing(rules.filter { it.id !in disabled }, context)

    /** Whether the check of [kind] applies the writing rules to the file at [path]. */
    fun applies(
        kind: TextKind,
        path: String
    ): Boolean = kind in kinds && reads(path)

    /**
     * Whether the writing rules read the file at [path] at all: a file outside `[writing] exclude`, the test data, the
     * copies of `vendor`, and the generated files that the adapter of its language declares.
     */
    fun reads(path: String): Boolean =
        exclusions.none { it.matches(path) } && fixtures.none { it.matches(path) } && !layout.manages(path) &&
            !generated(path)

    private fun generated(path: String): Boolean {
        val language = root?.let { Languages.of(it, path) } ?: return false
        return generated.getOrPut(language) { language.generated.map(::Glob) }.any { it.matches(path) }
    }

    /** The findings of the deterministic writing rules in [passages], each with the key of its rule. */
    fun findings(passages: List<Passage>): List<WritingFinding> = writing.findings(passages)

    /**
     * The violations of the deterministic writing rules in [passages], which hold one file or one commit, without the
     * findings whose rule key and line [exempt] exempts, as an exemption comment does.
     */
    fun violations(
        passages: List<Passage>,
        withLine: Boolean = true,
        properNouns: Set<String> = emptySet(),
        exempt: (String, Int) -> Boolean = { _, _ -> false }
    ): List<Violation> =
        writing.findings(passages, properNouns = properNouns).filterNot { exempt(it.rule, it.line) }.map {
            if (withLine) {
                Violation(
                    it.path,
                    it.line,
                    it.message
                )
            } else {
                Violation(it.path, null, "line ${it.line} ${it.message}")
            }
        }

    private companion object {
        const val MIN_REASON_WORDS = 2
        const val SENTENCE_LENGTH = "sentence-length"
    }
}
