package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.config.Config

/**
 * A class of the head noun of the subject of a verb (rule `no-personification`). [key] names the list of its nouns in
 * the rule and in `[writing]` of a repository. A noun of no list gives no finding.
 */
enum class NounClass(
    val key: String
) {
    PROGRAM("programs"),
    THING("things"),

    /** An act, such as a run or a retry, which a program does. */
    ACT("acts"),
    TEXT("texts");

    companion object {
        /** The nouns of each list of [config], such as `programs`, in lowercase. */
        fun lists(config: Config): Map<NounClass, Set<String>> =
            entries
                .mapNotNull { noun ->
                    noun.key.let { key ->
                        noun to
                            config
                                .strings(key)
                                .orEmpty()
                                .map(String::lowercase)
                                .toSet()
                    }
                }.toMap()
    }
}

/**
 * A class of the verbs of a person (rule `no-personification`) with the classes of the listed nouns that cannot do its
 * act as subjects, and the words of a message for the subjects that can.
 */
enum class VerbClass(
    val key: String,
    val unable: Set<NounClass>,
    val wording: String
) {
    MIND("mind", NounClass.entries.toSet(), "a person or a role"),
    CHOICE("choice", setOf(NounClass.THING, NounClass.TEXT), "a person, a role, or a program"),
    SPEECH("speech", setOf(NounClass.THING), "a person, a role, a text, or a program");

    companion object {
        fun of(key: String): VerbClass? = entries.firstOrNull { it.key == key }
    }
}
