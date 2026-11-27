package de.seuhd.codeslop.cli.checks.commit

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.junit.jupiter.api.Test

/** The cases of `scripts/test-check-commit-message.sh` of coffee-kitty and campus-coffee-consumption. */
class CommitMessageTest {
    private val checker = CommitMessage(CommitFormat())

    @ParameterizedTest(name = "{0}")
    @MethodSource("validMessages")
    fun `a message of the format passes`(
        name: String,
        message: String,
    ) {
        assertThat(checker.check(message, fromFile = true)).describedAs(name).isEmpty()
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidMessages")
    fun `a message that breaks the format reports the violation`(
        name: String,
        message: String,
        expected: List<String>,
    ) {
        assertThat(checker.check(message, fromFile = true)).describedAs(name).isEqualTo(expected)
    }

    @Test
    fun `a range keeps a line that starts with a hash, which a message file drops`() {
        val message = "docs: fix a typo\n\n- Correct the name.\n# not a comment in a commit\n"

        assertThat(checker.check(message, fromFile = true)).isEmpty()
        assertThat(checker.check(message, fromFile = false))
            .containsExactly("line 4 is neither a bullet ('- ') nor its continuation (two spaces): '# not a comment in a commit'")
    }

    @Test
    fun `a configured format changes the types, the limits, and the message`() {
        val format = CommitFormat(types = listOf("feat", "fix"), maxSubject = 20, maxBullets = 1)

        val violations = CommitMessage(format).check("docs: a subject of 27 chars\n\n- a\n- b\n", fromFile = true)

        assertThat(violations).containsExactly(
            "the subject 'docs: a subject of 27 chars' must have the form 'type(scope): description' with a type of " +
                "feat or fix",
            "the subject has 27 characters, more than 20",
            "the body has 2 bullets, more than 1",
        )
    }

    companion object {
        private const val VALID =
            "fix(data): name the SQL state of a refused value\n\n- PostgreSQL refuses NUL with SQL state 22021, a data\n" +
                "  exception.\n- The message now names the SQL state.\n"
        private val X66 = "x".repeat(66)

        @JvmStatic
        fun validMessages(): List<Arguments> =
            listOf(
                Arguments.of("bullets", VALID),
                Arguments.of("bullets and trailer", "$VALID\nCo-Authored-By: Claude <noreply@anthropic.com>\n"),
                Arguments.of("type without scope", "docs: shorten the README\n\n- Move the API section.\n"),
                Arguments.of("breaking change", "feat(api)!: require an acting user\n\n- Every endpoint needs one.\n"),
                Arguments.of("comment lines", "$VALID# Please enter the commit message.\n"),
                Arguments.of("diff below the scissors line", "$VALID# ------------------------ >8 ------------------------\ndiff --git a/x b/x\n"),
                Arguments.of("carriage returns", "docs: fix a typo\r\n\r\n- Correct the name of the task.\r\n"),
                Arguments.of("trailing spaces", "docs: fix a typo  \n\n- Correct the name of the task. \n"),
                Arguments.of("five bullets", "chore: tidy\n\n- a\n- b\n- c\n- d\n- e\n"),
                Arguments.of("72 characters", "docs: $X66\n\n- a\n"),
                Arguments.of("umlauts count as one character", "docs: ${"ä".repeat(66)}\n\n- a\n"),
                Arguments.of("release", "chore(release): 4.2.0\n\n- Release the changes of the changelog under 4.2.0.\n"),
            )

        @JvmStatic
        fun invalidMessages(): List<Arguments> =
            listOf(
                Arguments.of(
                    "no type",
                    "Name the SQL state of a refused value\n\n- a\n",
                    listOf(
                        "the subject 'Name the SQL state of a refused value' must have the form 'type(scope): description' " +
                            "with a type of feat, fix, docs, refactor, test, build, ci, chore, perf, or revert",
                    ),
                ),
                Arguments.of(
                    "unknown type",
                    "feature: add a chart\n\n- a\n",
                    listOf(
                        "the subject 'feature: add a chart' must have the form 'type(scope): description' with a type of " +
                            "feat, fix, docs, refactor, test, build, ci, chore, perf, or revert",
                    ),
                ),
                Arguments.of(
                    "upper-case scope",
                    "fix(API): name the state\n\n- a\n",
                    listOf(
                        "the subject 'fix(API): name the state' must have the form 'type(scope): description' with a type " +
                            "of feat, fix, docs, refactor, test, build, ci, chore, perf, or revert",
                    ),
                ),
                Arguments.of(
                    "subject of 73 characters",
                    "docs: ${X66}x\n\n- a\n",
                    listOf("the subject has 73 characters, more than 72"),
                ),
                Arguments.of("period at the end", "docs: fix a typo.\n\n- a\n", listOf("the subject ends with a period")),
                Arguments.of("empty message", "# only a comment\n", listOf("the message is empty")),
                Arguments.of(
                    "no body",
                    "docs: fix a typo\n",
                    listOf("a blank line and at least one bullet must follow the subject"),
                ),
                Arguments.of(
                    "no blank line",
                    "docs: fix a typo\n- a\n",
                    listOf("a blank line and at least one bullet must follow the subject"),
                ),
                Arguments.of(
                    "paragraph body",
                    "docs: fix a typo\n\nThe README named the wrong task.\n",
                    listOf(
                        "line 3 is neither a bullet ('- ') nor its continuation (two spaces): 'The README named the wrong task.'",
                        "the body has no bullet",
                    ),
                ),
                Arguments.of(
                    "six bullets",
                    "chore: tidy\n\n- a\n- b\n- c\n- d\n- e\n- f\n",
                    listOf("the body has 6 bullets, more than 5"),
                ),
                Arguments.of(
                    "bullet of three lines",
                    "chore: tidy\n\n- a\n  b\n  c\n",
                    listOf("bullet 1 has more than 2 lines"),
                ),
                Arguments.of(
                    "line of 73 characters",
                    "chore: tidy\n\n- ${"x".repeat(71)}\n",
                    listOf("line 3 has 73 characters, more than 72"),
                ),
                Arguments.of(
                    "blank line between bullets",
                    "chore: tidy\n\n- a\n\n- b\n",
                    listOf("line 4 is neither a bullet ('- ') nor its continuation (two spaces): ''"),
                ),
                Arguments.of(
                    "continuation without bullet",
                    "chore: tidy\n\n  a\n",
                    listOf(
                        "line 3 is neither a bullet ('- ') nor its continuation (two spaces): '  a'",
                        "the body has no bullet",
                    ),
                ),
                Arguments.of(
                    "asterisk bullet",
                    "chore: tidy\n\n* a\n",
                    listOf(
                        "line 3 is neither a bullet ('- ') nor its continuation (two spaces): '* a'",
                        "the body has no bullet",
                    ),
                ),
                Arguments.of(
                    "trailers without a blank line before them",
                    "chore: tidy\n\nCo-Authored-By: Claude <noreply@anthropic.com>\n",
                    listOf(
                        "line 3 is neither a bullet ('- ') nor its continuation (two spaces): " +
                            "'Co-Authored-By: Claude <noreply@anthropic.com>'",
                        "the body has no bullet",
                    ),
                ),
            )
    }
}
