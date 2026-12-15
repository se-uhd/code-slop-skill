package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.config.Config

/**
 * A class of nouns that can head the subject of a verb (rule `no-personification`). [key] names the list of these
 * nouns in the rule and in the `[writing]` table of a repository. A noun that is on none of the lists does not give a
 * finding.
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
        /** The nouns in each list of [config], such as `programs`, in lowercase. */
        fun lists(config: Config): Map<NounClass, Set<String>> =
            entries.associateWith { noun ->
                config
                    .strings(noun.key)
                    .orEmpty()
                    .map(String::lowercase)
                    .toSet()
            }
    }
}

/**
 * A class of verbs that name what a person does (rule `no-personification`). [unable] holds the noun classes that
 * cannot be the subject of such a verb, and [wording] names in a message the subjects that can.
 */
enum class VerbClass(
    val key: String,
    val unable: Set<NounClass>,
    val wording: String
) {
    MIND("mind", NounClass.entries.toSet(), "a person or a role"),
    CHOICE("choice", setOf(NounClass.THING, NounClass.TEXT), "a person, a role, or a program"),
    SPEECH("speech", setOf(NounClass.THING, NounClass.TEXT), "a person, a role, or a program");

    companion object {
        fun of(key: String): VerbClass? = entries.firstOrNull { it.key == key }
    }
}
