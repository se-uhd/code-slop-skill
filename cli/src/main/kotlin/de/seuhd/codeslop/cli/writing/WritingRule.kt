package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.catalog.Catalog
import de.seuhd.codeslop.cli.catalog.CatalogRule
import de.seuhd.codeslop.cli.catalog.Detection
import de.seuhd.codeslop.cli.config.Config
import java.util.ServiceLoader

/**
 * A rule in the catalog `rules/writing.toml`: the kinds of text that it applies to, the [detector] that finds its
 * cases, and the data for that detector, such as a list of words or patterns.
 */
class WritingRule(
    private val rule: CatalogRule,
    /** The position of the rule in its catalog, which orders the findings on one line. */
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
     * The convention that the rule sets, such as sentence case in headings, or null for a rule that finds a mark of
     * generated text. A finding of a convention is a candidate unless the repository follows the convention.
     */
    val convention: String? = config.string("convention")

    /** The kinds of text in which a finding of the rule is only a candidate and never blocks. */
    val candidateKinds: Set<TextKind> =
        config
            .strings("candidate-kinds")
            .orEmpty()
            .mapNotNull(TextKind::of)
            .toSet()

    /** The entries of the field `kinds` that are not a kind of text, which the catalog check reports. */
    val unknownKinds: List<String> = config.strings("kinds").orEmpty().filter { TextKind.of(it) == null }

    /** For a rule of the detector `words`, each word with the text to use instead. */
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

    /** The code points that show as an emoji by default, which have the Unicode property Emoji_Presentation. */
    val emoji: Set<Int> = ranges("emoji").flatten().toSet()

    /** The code points with the Unicode property Emoji that show as an emoji only before the variation selector. */
    val emojiWithSelector: Set<Int> = ranges("emoji-with-selector").flatten().toSet()
    val maxWords: Int? = config.int("max-words")

    /** The fewest words in a sentence that a rule for the range from `min-words` to `max-words` reports. */
    val minWords: Int? = config.int("min-words")
    val minRun: Int = config.int("min-run") ?: 2

    /** The common abbreviations that a text does not have to define. */
    val abbreviations: Set<String> = config.strings("abbreviations").orEmpty().toSet()

    /** The words that a convention writes in capitals, such as an HTTP method, which are not abbreviations. */
    val capitals: Set<String> = config.strings("capitals").orEmpty().toSet()

    /** The nouns in the lists `programs`, `things`, `acts`, and `texts` of a rule of the detector `subjects`. */
    val nouns: Map<NounClass, Set<String>> = NounClass.lists(config)

    private val verbTable: Map<String, List<String>> = lists(config.value("verbs"))

    /** The verbs in each class of the table `verbs`, such as `mind = ["know"]`, in their base form. */
    val verbs: Map<VerbClass, List<String>> =
        verbTable.mapNotNull { (key, verbs) -> VerbClass.of(key)?.let { it to verbs } }.toMap()

    /** The keys of the table `verbs` that are not a verb class, which the catalog check reports. */
    val unknownVerbClasses: List<String> = verbTable.keys.filter { VerbClass.of(it) == null }

    /**
     * The past tense of each verb in [verbs] that does not form it with a plain `-ed`, and its past participle when
     * that differs, as in `know = ["knew", "known"]`.
     */
    val pastTense: Map<String, List<String>> = lists(config.value("past-tense"))

    /** The verbs in [verbs] that count only in the naming frame `call X Y`. */
    val namingVerbs: Set<String> = config.strings("naming-verbs").orEmpty().toSet()

    /** The verbs in [verbs] with an `-s` form that is also a plural noun, such as `names`. */
    val nounForms: Set<String> = config.strings("noun-forms").orEmpty().toSet()

    /** The nouns that can stand before a name in apposition, such as `argument` in `the argument root`. */
    val nameNouns: Set<String> = config.strings("name-nouns").orEmpty().toSet()

    /** The regular expressions in the list [key] of the rule, such as the labels for the detector `deferrals`. */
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

    /** A finding of this rule at [line] of [passage]. [candidate] marks it as a candidate for any rule. */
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
         * The kinds of the examples that show [kind]: [kind] itself, `doc` for an instruction, and `post` and `doc` for
         * a session text, such as a brief or a reply.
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
 * A detector for the rules in `rules/writing.toml` that name it in their field `detector`, such as `words` for the
 * rules with a list of words. Each detector is a service in `META-INF/services`, so a new detector needs a class and a
 * line there and no change to other code.
 */
interface WritingDetector {
    /** The name that a rule gives in its field `detector`. */
    val name: String

    /** The cases of [rule] in [passages], which are the passages of one file or one commit in their order. */
    fun find(
        rule: WritingRule,
        passages: List<Passage>,
        context: WritingContext
    ): List<WritingFinding>
}

/** The registry of the writing detectors. */
object WritingDetectors {
    val all: List<WritingDetector> by lazy {
        ServiceLoader.load(WritingDetector::class.java, WritingDetector::class.java.classLoader).toList()
    }

    fun byName(name: String?): WritingDetector? = all.firstOrNull { it.name == name }
}
