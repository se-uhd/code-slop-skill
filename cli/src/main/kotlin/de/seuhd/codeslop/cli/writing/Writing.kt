package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.catalog.Detection
import de.seuhd.codeslop.cli.check.AvoidedWords
import de.seuhd.codeslop.cli.check.CheckedFiles
import de.seuhd.codeslop.cli.check.Violation
import de.seuhd.codeslop.cli.config.Config
import de.seuhd.codeslop.cli.glossary.Glossary
import de.seuhd.codeslop.cli.util.RepositoryPaths
import java.nio.file.Path
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

/**
 * The facts about the repository that the detectors use: the words that it and its glossary avoid, and the maximum
 * sentence length that `[writing] max-sentence-words` sets in place of the maximum of the rule.
 */
data class WritingContext(
    val vocabulary: AvoidedWords = AvoidedWords(emptyMap()),
    val maxSentenceWords: Int? = null,
    /** The words that the Markdown files in the repository capitalize in the middle of a sentence. */
    val properNouns: Set<String> = emptySet(),
    /**
     * The kinds of text in which a check outside the writing rules fails on avoided words, such as
     * `no-avoided-words-in-comments` for comments.
     */
    val vocabularyKinds: Set<TextKind> = emptySet(),
    /** The terms and variants in the glossary of the repository, which define the abbreviations among them. */
    val glossary: Set<String> = emptySet(),
    /** The keys of the convention rules that the repository follows, from `[writing] conventions`. */
    val conventions: Set<String> = emptySet(),
    /** The nouns in `[writing] programs`, `things`, `acts`, and `texts`, which override the classes in the rule. */
    val nouns: Map<NounClass, Set<String>> = emptyMap()
) {
    companion object {
        private const val GLOSSARY = "GLOSSARY.md"

        /**
         * The context of the repository at [root] with [config]: its avoided words, the settings in `[writing]`, and
         * the names in the glossary at `[vocabulary] glossary`, or else at `GLOSSARY.md`.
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
                conventions = table.strings("conventions").orEmpty().toSet(),
                nouns = NounClass.lists(table)
            )
        }
    }
}

/** Applies the rules of the writing catalog through their detectors to the passages of one file or one commit. */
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
     * The findings of the rules with [detections] in [passages], except on lines in a language other than English. A
     * candidate counts only with [Detection.HEURISTIC], and so does a finding of a convention that the repository does
     * not follow. An avoided word is left to its own check in the kinds of text where that check fails.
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
 * The deterministic writing rules that a check applies to its kind of text, as the `[writing]` table of
 * `code-slop.toml` sets them. The table holds `kinds`, `exclude` with a reason, the `conventions` that the repository
 * follows, and `max-sentence-words`, which needs a reason above the maximum of `sentence-within-word-limit`.
 * `[writing.rules.<key>]` turns a rule off with `enabled = false` and a `reason` of at least two words. The rules read
 * the files that [CheckedFiles] selects, in the checks and in [WritingReport].
 */
class WritingChecks(
    config: Config,
    root: Path,
    catalog: Catalog = Catalog.bundled,
    /** The kinds of text in which the check also fails on avoided words, as in [WritingContext]. */
    vocabularyKinds: Set<TextKind> = emptySet()
) {
    private val table = config.table("writing")
    val kinds: Set<TextKind> by lazy {
        table
            .strings("kinds")
            .orEmpty()
            .mapNotNull(TextKind::of)
            .toSet()
    }

    /** The files that the writing rules read, which are the files that the comment and message checks read. */
    val files = CheckedFiles(root, config)
    private val rules = WritingRule.of(catalog)
    private val disabled: Map<String, Config> by lazy {
        table.table("rules").values.keys.associateWith { table.table("rules").table(it) }.filterValues {
            it.bool("enabled") == false
        }
    }

    private val context by lazy { WritingContext.of(config, root, vocabularyKinds) }

    /**
     * The problems in the configuration. These are the type problems that [WritingSettings] finds, or else unknown
     * kinds and rules, rules turned off without a reason, conventions that are not convention rules, and invalid
     * entries of `exclude`.
     */
    val problems: List<String> by lazy {
        WritingSettings
            .problems(table, rules.firstOrNull { it.detector == SENTENCE_LENGTH }?.maxWords ?: Int.MAX_VALUE)
            .ifEmpty { settingProblems() }
    }

    private val writing by lazy { Writing(rules.filter { it.id !in disabled }, context) }

    private fun settingProblems(): List<String> =
        buildList {
            addAll(
                table.strings("kinds").orEmpty().filter { TextKind.of(it) == null }.map {
                    "[writing] kinds names \"$it\", which is not one of ${TextKind.entries.joinToString(
                        ", "
                    ) { kind -> kind.key }}."
                }
            )
            addAll(
                table.table("rules").values.keys.filter { id -> rules.none { it.id == id } }.map {
                    "[writing.rules.$it] does not name a rule of the writing catalog."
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
                    "[writing] conventions names $it, which is not a convention rule such as sentence-case-headings."
                }
            )
            addAll(WritingExclusion.problems(table))
        }

    /** Whether the check for [kind] applies the writing rules to the file at [path], which [files] must read. */
    fun applies(
        kind: TextKind,
        path: String
    ): Boolean = kind in kinds && files.reads(path)

    /** The findings of the deterministic writing rules in [passages], each with the key of its rule. */
    fun findings(passages: List<Passage>): List<WritingFinding> = writing.findings(passages)

    /**
     * The violations of the deterministic writing rules in the [passages] of one file or one commit, except the
     * findings that [exempt] exempts by rule key and line, as an exemption comment does.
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
