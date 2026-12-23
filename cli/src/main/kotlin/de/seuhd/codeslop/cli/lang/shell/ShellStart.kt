package de.seuhd.codeslop.cli.lang.shell

/**
 * The directory at the start of a path, from a spelling such as `$BATS_TEST_DIRNAME` or
 * `$(dirname "${BASH_SOURCE[0]}")`. It is the directory of the test when [test] is true, or else that of the sourcing
 * file. The spelling is the first part of the word, before a `/` or the end of the word.
 */
class ShellStart private constructor(
    val test: Boolean
) {
    /** [testDirectory] when the spelling names the test directory, or else [directory], that of the sourcing file. */
    fun folder(
        testDirectory: String,
        directory: String
    ): String = if (test) testDirectory else directory

    companion object {
        /** The start of [word], or null when the word does not start with a listed spelling before a `/` or its end. */
        fun of(word: ShellWord): ShellStart? {
            val test = SPELLINGS[word.leading] ?: return null
            return ShellStart(test).takeIf { word.rest.isEmpty() || word.rest.startsWith("/") }
        }

        private val SPELLINGS =
            mapOf(
                $$"$BATS_TEST_DIRNAME" to true,
                $$"${BATS_TEST_DIRNAME}" to true,
                $$"${BATS_TEST_FILENAME%/*}" to true,
                $$"$(dirname $BATS_TEST_FILENAME)" to true,
                $$"${BASH_SOURCE%/*}" to false,
                $$"${BASH_SOURCE[0]%/*}" to false,
                $$"$(dirname ${BASH_SOURCE[0]})" to false
            )
    }
}
