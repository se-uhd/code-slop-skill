package de.seuhd.codeslop.cli.writing.detectors

import de.seuhd.codeslop.cli.writing.NounClass
import de.seuhd.codeslop.cli.writing.Passage
import de.seuhd.codeslop.cli.writing.VerbClass
import de.seuhd.codeslop.cli.writing.WritingContext
import de.seuhd.codeslop.cli.writing.WritingDetector
import de.seuhd.codeslop.cli.writing.WritingFinding
import de.seuhd.codeslop.cli.writing.WritingRule

/**
 * Finds the verbs of a person with a subject that cannot do the act (rule `no-personification`). The subject is the
 * head noun that the verb agrees with, also when an of-phrase, an adverb, a modal verb, or a negation stands between
 * them. The noun lists in the rule and in `[writing]` classify it as a program, a thing, an act, or a text. A noun on
 * none of the lists, a code span, and a name do not give a finding. A name is a word with a capital in the middle of a
 * sentence, here or elsewhere in the text.
 */
class SubjectsDetector : WritingDetector {
    override val name = "subjects"

    override fun find(
        rule: WritingRule,
        passages: List<Passage>,
        context: WritingContext
    ): List<WritingFinding> {
        val lexicon = Lexicon(rule, context.nouns)
        val names = context.properNouns + TitleCaseDetector.properNouns(passages)
        return passages.flatMap { passage ->
            passage.sentences.flatMap { sentence ->
                Clause(sentence.text, lexicon, names).cases().map { case ->
                    rule.finding(passage, sentence.line, case.message)
                }
            }
        }
    }
}

internal enum class Form { BASE, PRESENT, PAST }

internal data class Verb(
    val word: String,
    val verbClass: VerbClass,
    val form: Form,
    val ambiguous: Boolean,
    val naming: Boolean,
    val nounForm: Boolean
)

internal data class Subject(
    val wording: String,
    val classes: Set<NounClass>
)

internal data class Case(
    val message: String
)

internal class Lexicon(
    private val rule: WritingRule,
    added: Map<NounClass, Set<String>>
) {
    private val nouns: Map<String, Set<NounClass>> = classes(rule.nouns) + classes(added)

    private val verbs: Map<String, Verb> =
        rule.verbs
            .flatMap { (verbClass, bases) -> bases.flatMap { forms(it, verbClass, rule) } }
            .associateBy { it.word }

    fun verb(word: String): Verb? = verbs[word]

    fun appositive(
        head: String,
        before: String?
    ): Boolean = classes(listOf(head)) == null && before in rule.nameNouns

    fun classes(words: List<String>): Set<NounClass>? {
        val singulars = singulars(words.last())
        val compounds = words.getOrNull(words.size - 2)?.let { modifier -> singulars.map { "$modifier $it" } }
        val parts = singulars.map { it.substringAfterLast('-') }
        return buildList {
            addAll(compounds.orEmpty())
            addAll(singulars)
            addAll(parts)
        }.firstNotNullOfOrNull { nouns[it] }
    }

    fun judge(
        subject: Subject,
        verb: Verb
    ): Case? {
        val message = "has ${subject.wording} as the subject of \"${verb.word}\", which needs ${verb.verbClass.wording}"
        return Case(
            message
        ).takeIf { subject.classes.isNotEmpty() && verb.verbClass.unable.containsAll(subject.classes) }
    }

    private fun classes(lists: Map<NounClass, Set<String>>): Map<String, Set<NounClass>> =
        lists
            .flatMap { (noun, words) -> words.map { it.lowercase() to noun } }
            .groupBy({ it.first }, { it.second })
            .mapValues { it.value.toSet() }

    private fun singulars(word: String): List<String> =
        listOfNotNull(
            word,
            word.removeSuffix("s").takeIf { word.endsWith("s") },
            word.removeSuffix("es").takeIf { word.endsWith("es") },
            word.removeSuffix("ies").plus("y").takeIf { word.endsWith("ies") }
        )

    private fun forms(
        base: String,
        verbClass: VerbClass,
        rule: WritingRule
    ): List<Verb> {
        val irregular = rule.pastTense[base]
        val past = irregular?.firstOrNull() ?: past(base)
        val naming = base in rule.namingVerbs
        val nounForm = base in rule.nounForms
        return listOf(
            Verb(base, verbClass, Form.BASE, ambiguous = false, naming, nounForm = false),
            Verb(present(base), verbClass, Form.PRESENT, ambiguous = false, naming, nounForm),
            Verb(past, verbClass, Form.PAST, ambiguous = irregular?.getOrNull(1) == null, naming, nounForm = false)
        )
    }

    private fun present(base: String): String =
        when {
            consonantBeforeY(base) -> base.dropLast(1) + "ies"
            SIBILANTS.any(base::endsWith) -> base + "es"
            else -> base + "s"
        }

    private fun past(base: String): String =
        when {
            base.endsWith("e") -> base + "d"
            consonantBeforeY(base) -> base.dropLast(1) + "ied"
            else -> base + "ed"
        }

    private fun consonantBeforeY(base: String): Boolean =
        base.endsWith("y") && base.getOrNull(base.length - 2)?.let { it !in VOWELS } == true

    private companion object {
        private val SIBILANTS = listOf("s", "x", "z", "ch", "sh", "o")
        private const val VOWELS = "aeiou"
    }
}
