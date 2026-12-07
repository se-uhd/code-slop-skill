package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.catalog.CatalogRule
import de.seuhd.codeslop.cli.catalog.Detection
import de.seuhd.codeslop.cli.config.Config
import java.util.ServiceLoader

/**
 * A rule of the catalog `rules/writing.toml`: the kinds of text that it applies to, the [detector] that finds its
 * cases, and the data of that detector, such as a list of words or of patterns.
 */
class WritingRule(
    private val rule: CatalogRule,
    /** The position of the rule in its catalog, which orders the findings of one line. */
    val position: Int = 0
) {
    val id: String get() = rule.id
    val title: String get() = rule.title
    val detection: Detection? get() = rule.detection
    private val config: Config get() = rule.config

    val detector: String? = config.string("detector")
    val kinds: Set<TextKind> =
        config
            .strings("kinds")
            .orEmpty()
            .mapNotNull(TextKind::of)
            .toSet()

    /**
     * The convention that the rule states, such as the sentence case of headings, or null for a rule that finds a mark
     * of generated text. A finding of a convention is a candidate unless the repository follows it.
     */
    val convention: String? = config.string("convention")

    /** The kinds of text in which a finding of the rule is only a candidate, which never blocks. */
    val candidateKinds: Set<TextKind> =
        config
            .strings("candidate-kinds")
            .orEmpty()
            .mapNotNull(TextKind::of)
            .toSet()

    /** The names of [kinds] that name no kind of text, which the catalog check reports. */
    val unknownKinds: List<String> = config.strings("kinds").orEmpty().filter { TextKind.of(it) == null }

    /** The words of a rule of the detector `words`, each with the text to use instead. */
    val words: Map<String, String> =
        (config.value("words") as? Map<*, *>).orEmpty().entries.associate { it.key.toString() to it.value.toString() }

    /** The words of [words] that give only candidates, because they also have a literal or a technical sense. */
    val candidateWords: Set<String> = config.strings("candidate-words").orEmpty().toSet()
    val patterns: List<Regex> = config.strings("patterns").orEmpty().map(::Regex)
    val scope: String = config.string("scope") ?: "line"
    val characters: Set<Int> =
        config
            .strings("characters")
            .orEmpty()
            .flatMap { text -> text.codePoints().toArray().asList() }
            .toSet()
    val ranges: List<IntRange> = ranges("ranges")

    /** The code points that show as an emoji by default, the property Emoji_Presentation of Unicode. */
    val emoji: Set<Int> = ranges("emoji").flatten().toSet()

    /** The code points of the property Emoji of Unicode that show as an emoji only before the variation selector. */
    val emojiWithSelector: Set<Int> = ranges("emoji-with-selector").flatten().toSet()
    val maxWords: Int? = config.int("max-words")

    /** The fewest words of a sentence that a rule of the band of `min-words` to `max-words` reports. */
    val minWords: Int? = config.int("min-words")
    val minRun: Int = config.int("min-run") ?: 2

    /** The common abbreviations that need no definition in a text. */
    val abbreviations: Set<String> = config.strings("abbreviations").orEmpty().toSet()

    /** The words that a convention writes in capitals, such as a method of HTTP, which are no abbreviations. */
    val capitals: Set<String> = config.strings("capitals").orEmpty().toSet()

    /** The nouns of the lists `programs`, `things`, and `texts` of a rule of the detector `subjects`. */
    val nouns: Map<NounClass, Set<String>> = NounClass.lists(config)

    private val verbTable: Map<String, List<String>> = lists(config.value("verbs"))

    /** The verbs of each class of the table `verbs`, such as `mind = ["know"]`, in their base form. */
    val verbs: Map<VerbClass, List<String>> =
        verbTable.mapNotNull { (key, verbs) -> VerbClass.of(key)?.let { it to verbs } }.toMap()

    /** The keys of the table `verbs` that name no class of verbs, which the catalog check reports. */
    val unknownVerbClasses: List<String> = verbTable.keys.filter { VerbClass.of(it) == null }

    /**
     * The past tense of each verb of [verbs] whose past tense does not end in a plain `-ed`, and its past participle
     * when that differs, as in `know = ["knew", "known"]`.
     */
    val pastTense: Map<String, List<String>> = lists(config.value("past-tense"))

    /** The verbs of [verbs] that count only in the frame `call X Y`, which gives a name. */
    val namingVerbs: Set<String> = config.strings("naming-verbs").orEmpty().toSet()

    /** The verbs of [verbs] whose form with `-s` is also a plural noun, such as `names`. */
    val nounForms: Set<String> = config.strings("noun-forms").orEmpty().toSet()

    /** The nouns of the lists after which a name stands, as `root` in `the argument root`. */
    val nameNouns: Set<String> = config.strings("name-nouns").orEmpty().toSet()

    /** The regular expressions of the list [key] of the rule, such as the labels of the detector `deferrals`. */
    fun regexes(key: String): List<Regex> = config.strings(key).orEmpty().map(::Regex)

    /** The examples of the rule, each with its kind of text and a bad and a good text. */
    val examples: List<Example> =
        (config.value("examples") as? List<*>).orEmpty().filterIsInstance<Map<*, *>>().map {
            Example(it["kind"].toString(), it["bad"]?.toString(), it["good"]?.toString())
        }

    /** An example of a rule: a [bad] text that the detector finds and a [good] text that it does not. */
    data class Example(
        val kind: String,
        val bad: String?,
        val good: String?
    )

    /** A finding of this rule at [line] of [passage], which is a [candidate] also outside a heuristic rule. */
    fun finding(
        passage: Passage,
        line: Int,
        message: String,
        candidate: Boolean = false
    ): WritingFinding =
        WritingFinding(
            id,
            passage.path,
            line,
            "$message ($id: $title)",
            candidate = candidate || detection == Detection.HEURISTIC || passage.kind in candidateKinds
        )

    private fun lists(table: Any?): Map<String, List<String>> =
        (table as? Map<*, *>).orEmpty().entries.associate { (key, values) ->
            key.toString() to (values as? List<*>).orEmpty().map { it.toString() }
        }

    private fun ranges(key: String): List<IntRange> =
        config.strings(key).orEmpty().map { range ->
            val (from, to) = (range.split('-') + range).take(2).map { it.toInt(HEX) }
            from..to
        }

    companion object {
        const val CATALOG = "writing"
        private const val HEX = 16

        /**
         * The kinds of the examples that show [kind]: its own, for an instruction a document, and for a text of a
         * session a post or a document.
         */
        fun exampleKinds(kind: TextKind): Set<String> =
            when {
                kind.session -> setOf(kind.key, TextKind.POST.key, TextKind.DOC.key)
                kind == TextKind.INSTRUCTION -> setOf(kind.key, TextKind.DOC.key)
                else -> setOf(kind.key)
            }

        /** The rules of the writing catalog in [catalog]. */
        fun of(catalog: Catalog): List<WritingRule> =
            catalog.rules.filter { it.catalog == CATALOG }.mapIndexed { index, rule -> WritingRule(rule, index) }
    }
}

/**
 * A detector of the rules of `rules/writing.toml` that name it in their field `detector`, such as `words` for the
 * rules with a list of words. Each detector is a service in `META-INF/services`, so a new kind of detection adds a
 * class and a line there and changes no other code.
 */
interface WritingDetector {
    /** The name that a rule gives in its field `detector`. */
    val name: String

    /** The cases of [rule] in [passages], which hold the passages of one file or one commit in their order. */
    fun find(
        rule: WritingRule,
        passages: List<Passage>,
        context: WritingContext
    ): List<WritingFinding>
}

/** The registry of the detectors of the writing rules. */
object WritingDetectors {
    val all: List<WritingDetector> by lazy {
        ServiceLoader.load(WritingDetector::class.java, WritingDetector::class.java.classLoader).toList()
    }

    fun byName(name: String?): WritingDetector? = all.firstOrNull { it.name == name }
}
