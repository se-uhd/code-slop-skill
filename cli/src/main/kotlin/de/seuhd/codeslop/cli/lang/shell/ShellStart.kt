package de.seuhd.codeslop.cli.lang.shell

/**
 * The directory at the start of a path without its quotes, from a spelling that docs/design.md lists, such as
 * `$BATS_TEST_DIRNAME` or `$(dirname ${BASH_SOURCE[0]})`. It is the directory of the test when [test] is true, or
 * else that of the sourcing file. The spelling ends at [end], before a `/` or the end of the path.
 */
class ShellStart private constructor(
    val test: Boolean,
    val end: Int
) {
    /** [testDirectory] when the spelling names the test directory, or else [directory], that of the sourcing file. */
    fun folder(
        testDirectory: String,
        directory: String
    ): String = if (test) testDirectory else directory

    companion object {
        /** The start of [word], or null when [word] does not start with a listed spelling before a `/` or its end. */
        fun of(word: String): ShellStart? =
            SPELLINGS.entries
                .firstOrNull { (spelling, _) ->
                    word.startsWith(spelling) && word.getOrNull(spelling.length).let { it == null || it == '/' }
                }?.let { (spelling, test) -> ShellStart(test, spelling.length) }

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
