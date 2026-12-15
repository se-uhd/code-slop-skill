package de.seuhd.codeslop.cli.checks.commit

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

// code-slop: allow-file repeats-production-text the messages must match those of the old checks, which the parity
// runs compare

/**
 * The cases of `scripts/test-check-commit-message.sh` in coffee-kitty and campus-coffee-consumption, with the format
 * that their `[commit]` tables set: a required body of bullets and lowercase scopes.
 */
class CommitMessageTest {
    private val checker = CommitMessage(BULLETS)

    @ParameterizedTest(name = "{0}")
    @MethodSource("validMessages")
    fun `a message of the format passes`(
        name: String,
        message: String
    ) {
        assertThat(checker.check(message, fromFile = true)).describedAs(name).isEmpty()
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidMessages")
    fun `a message that breaks the format reports the violation`(
        name: String,
        message: String,
        expected: List<String>
    ) {
        assertThat(checker.check(message, fromFile = true)).describedAs(name).isEqualTo(expected)
    }

    @Test
    fun `the old rules of coffee-kitty drop hash lines everywhere and keep trailing whitespace and the scissors`() {
        val old =
            CommitMessage(
                BULLETS.copy(
                    cleanup = Cleanup(commentLinesAlways = true, scissors = false, trimTrailingWhitespace = false)
                )
            )
        val hash = "docs: fix a typo\n\n- Correct the name.\n# a comment line\n"
        val spaces = "docs: fix a typo\n\n- Correct the name.${" ".repeat(70)}\n"

        assertThat(old.check(hash, fromFile = false)).isEmpty()
        assertThat(old.check(spaces, fromFile = true)).hasSize(1)
        assertThat(checker.check(spaces, fromFile = true)).isEmpty()
    }

    @Test
    fun `without the scissors rule, the diff below the scissors line belongs to the message`() {
        val message = "docs: fix a typo\n\n- a\n$SCISSORS\ndiff --git a/x b/x\n"
        val old = CommitMessage(BULLETS.copy(cleanup = Cleanup(scissors = false)))

        assertThat(checker.check(message, fromFile = true)).isEmpty()
        assertThat(old.check(message, fromFile = true)).containsExactly(neither(4, "diff --git a/x b/x"))
    }

    @Test
    fun `a range keeps a line that starts with a hash, which a message file drops`() {
        val message = "docs: fix a typo\n\n- Correct the name.\n# not a comment in a commit\n"

        assertThat(checker.check(message, fromFile = true)).isEmpty()
        assertThat(checker.check(message, fromFile = false))
            .containsExactly(
                "line 4 is neither a bullet ('- ') nor its continuation (two spaces): '# not a comment in a commit'"
            )
    }

    @Test
    fun `a configured format changes the types, the limits, and the message`() {
        val format = BULLETS.copy(types = listOf("feat", "fix"), maxSubject = 20, maxBullets = 1)

        val violations = CommitMessage(format).check("docs: a subject of 27 chars\n\n- a\n- b\n", fromFile = true)

        assertThat(violations).containsExactly(
            "the subject 'docs: a subject of 27 chars' must have the form 'type(scope): description' with a type of " +
                "feat or fix",
            "the subject has 27 characters, more than 20",
            "the body has 2 bullets, more than 1"
        )
    }

    @Test
    fun `the options of pi-mail require a listed scope, collapse blank lines, and take a body of trailers`() {
        val format =
            BULLETS.copy(
                scopes = listOf("ext", "repo"),
                scopeRequired = true,
                collapseBlankLines = true,
                trailer = Regex("^(?:BREAKING CHANGE|[A-Za-z][A-Za-z0-9-]*): \\S"),
                trailersAfterSubject = true
            )
        val checker = CommitMessage(format)

        assertThat(checker.check("fix(ext): keep it\n\n\n- a\n", fromFile = true)).isEmpty()
        assertThat(
            checker.check("fix: keep it\n\n- a\n", fromFile = true).single()
        ).endsWith("and a scope of ext or repo")
        assertThat(checker.check("fix(ext): keep it\n\nCo-Authored-By: A\n", fromFile = true))
            .containsExactly("a bullet must follow the subject, before the trailers")
    }

    @Test
    fun `two blank lines before the trailers leave a body without a bullet by default`() {
        assertThat(checker.check("docs: fix\n\n\nCo-Authored-By: A\n", fromFile = false)).containsExactly(NO_BULLET)
    }

    @Test
    fun `with trailers after the subject, two blank lines before the trailers still do not leave a bullet`() {
        val checker = CommitMessage(BULLETS.copy(trailersAfterSubject = true))

        assertThat(checker.check("docs: fix\n\n\nCo-Authored-By: A\n", fromFile = false))
            .containsExactly("a bullet must follow the subject, before the trailers")
    }

    @Test
    fun `a last paragraph with a line that is no trailer belongs to the body`() {
        val message = "docs: fix\n\n- a\n\nCo-Authored-By: A\nnot a trailer\n"

        assertThat(checker.check(message, fromFile = false)).containsExactly(
            neither(4, ""),
            neither(5, "Co-Authored-By: A"),
            neither(6, "not a trailer")
        )
    }

    @Test
    fun `collapsing blank lines drops the leading ones, which otherwise leave an empty subject`() {
        val message = "\n\nfix(ext): keep it\n\n\n- a\n"

        assertThat(CommitMessage(BULLETS.copy(collapseBlankLines = true)).check(message, fromFile = false)).isEmpty()
        assertThat(checker.check(message, fromFile = false)).contains(form(""))
    }

    @Test
    fun `a scope outside the listed scopes breaks the form`() {
        val checker = CommitMessage(BULLETS.copy(scopes = listOf("ext", "repo")))

        assertThat(checker.check("fix(repo): keep it\n\n- a\n", fromFile = true)).isEmpty()
        assertThat(checker.check("fix(other): keep it\n\n- a\n", fromFile = true)).containsExactly(
            "the subject 'fix(other): keep it' must have the form 'type(scope): description' with a type of " +
                "$TYPES and a scope of ext or repo"
        )
    }

    @Test
    fun `the count of UTF-16 code units makes a character outside the BMP count twice`() {
        val message = "docs: ${"😀".repeat(34)}\n\n- a\n"

        assertThat(checker.check(message, fromFile = true)).isEmpty()
        assertThat(CommitMessage(BULLETS.copy(utf16 = true)).check(message, fromFile = true))
            .containsExactly("the subject has 74 characters, more than 72")
    }

    @Test
    fun `a message that Git writes for a revert, a fixup, a squash, or an amend passes`() {
        val messages =
            listOf(
                "Revert \"feat: add the cache\"\n\nThis reverts commit ${"a".repeat(40)}.\n",
                "fixup! feat: add the cache\n",
                "squash! feat: add the cache\n\nMerge the cache into the store.\n",
                "amend! feat: add the cache\n\nfeat: add the cache of the prices\n"
            )

        assertThat(messages.map { checker.check(it, fromFile = false) }).allSatisfy { assertThat(it).isEmpty() }
    }

    @Test
    fun `the footers of Conventional Commits, BREAKING CHANGE and a token with a hash, are trailers`() {
        val message =
            "feat(api)!: require an acting user\n\n- Every endpoint needs one.\n\n" +
                "BREAKING CHANGE: a client sends the user.\nRefs #12\n"

        assertThat(checker.check(message, fromFile = false)).isEmpty()
    }

    @Test
    fun `the defaults of a table without keys are those of Conventional Commits, with a free and optional body`() {
        val checker = CommitMessage(CommitFormat())

        assertThat(checker.check("fix(API): name the state\n", fromFile = false)).isEmpty()
        assertThat(checker.check("feat: greet\n\nThe app greets the user.\n\nIt says hello.\n", false)).isEmpty()
        assertThat(checker.check("feat: greet\nThe app greets the user.\n", fromFile = false))
            .containsExactly("a blank line must separate the subject from the body")
        val long = "feat: ${"x".repeat(81)}.\n\n${"x".repeat(100)}\n"
        assertThat(checker.check(long, fromFile = false)).isEmpty()
        assertThat(CommitMessage(BULLETS.copy(body = CommitFormat.BodyStyle.FREE)).check(long, fromFile = false))
            .containsExactly(
                "the subject has 88 characters, more than 72",
                "the subject ends with a period",
                "line 3 has 100 characters, more than 72"
            )
        assertThat(checker.check("Greet the user\n", fromFile = false)).containsExactly(form("Greet the user"))
    }

    @Test
    fun `the configuration chooses a required body, a body of bullets, and the summary, each on its own`() {
        val required = CommitMessage(CommitFormat(bodyRequired = true))
        val optionalBullets = CommitMessage(BULLETS.copy(bodyRequired = false))
        val noSummary = CommitMessage(BULLETS.copy(summary = false))
        val twoSentences = CommitMessage(BULLETS.copy(maxSummarySentences = 2))
        val summary = "docs: fix a typo\n\nThe README named the wrong task. It is fixed.\n\n- a\n"

        assertThat(required.check("feat: greet\n", false))
            .containsExactly("a blank line and a body must follow the subject")
        assertThat(required.check("feat: greet\n\nThe app greets.\n", false)).isEmpty()
        assertThat(optionalBullets.check("feat: greet\n", false)).isEmpty()
        assertThat(optionalBullets.check("feat: greet\n\nThe app greets.\n", false))
            .containsExactly("a blank line and at least one bullet must follow the summary")
        assertThat(noSummary.check(summary, false)).containsExactly(neither(3, summary.lines()[2]), neither(4, ""))
        assertThat(twoSentences.check(summary, false)).isEmpty()
    }

    @Test
    fun `with trailers after the subject, a body of trailers needs a body only when the configuration requires one`() {
        val message = "fix(ext): keep it\n\nCo-Authored-By: A\n"

        assertThat(CommitMessage(CommitFormat(trailersAfterSubject = true)).check(message, false)).isEmpty()
        assertThat(CommitMessage(CommitFormat(trailersAfterSubject = true, bodyRequired = true)).check(message, false))
            .containsExactly("a body must follow the subject, before the trailers")
    }

    companion object {
        private val BULLETS =
            CommitFormat(
                body = CommitFormat.BodyStyle.BULLETS,
                bodyRequired = true,
                scopePattern = "[a-z0-9-]+",
                maxSubject = 72,
                maxLine = 72,
                subjectPeriod = false
            )
        private const val VALID =
            "fix(data): name the SQL state of a refused value\n\n" +
                "- PostgreSQL refuses NUL with SQL state 22021, a data\n  exception.\n" +
                "- The message now names the SQL state.\n"
        private const val SCISSORS = "# ------------------------ >8 ------------------------"
        private val X66 = "x".repeat(66)
        private const val TYPES = "feat, fix, docs, refactor, test, build, ci, chore, perf, or revert"

        private fun form(subject: String) =
            "the subject '$subject' must have the form 'type(scope): description' with a type of $TYPES"

        private fun neither(
            line: Int,
            text: String
        ) = "line $line is neither a bullet ('- ') nor its continuation (two spaces): '$text'"

        @JvmStatic
        fun validMessages(): List<Arguments> =
            listOf(
                Arguments.of("bullets", VALID),
                Arguments.of("bullets and trailer", "$VALID\nCo-Authored-By: Claude <noreply@anthropic.com>\n"),
                Arguments.of("type without scope", "docs: shorten the README\n\n- Move the API section.\n"),
                Arguments.of("breaking change", "feat(api)!: require an acting user\n\n- Every endpoint needs one.\n"),
                Arguments.of("comment lines", "$VALID# Please enter the commit message.\n"),
                Arguments.of("diff below the scissors line", "$VALID$SCISSORS\ndiff --git a/x b/x\n"),
                Arguments.of("carriage returns", "docs: fix a typo\r\n\r\n- Correct the name of the task.\r\n"),
                Arguments.of("trailing spaces", "docs: fix a typo  \n\n- Correct the name of the task. \n"),
                Arguments.of("five bullets", "chore: tidy\n\n- a\n- b\n- c\n- d\n- e\n"),
                Arguments.of("72 characters", "docs: $X66\n\n- a\n"),
                Arguments.of("body line of 72 characters", "docs: fix\n\n- ${"x".repeat(70)}\n"),
                Arguments.of("no final newline", "docs: fix a typo\n\n- Correct the name of the task."),
                Arguments.of("umlauts count as one character", "docs: ${"ä".repeat(66)}\n\n- a\n"),
                Arguments.of("release", "chore(release): 4.2.0\n\n- Release the changes under 4.2.0.\n"),
                Arguments.of("summary", "docs: fix a typo\n\nThe README named the wrong task.\n\n- a\n"),
                Arguments.of(
                    "summary of two lines and trailers",
                    "docs: fix a typo\n\nThe README named the wrong task of the build,\nwhich the check runs.\n\n" +
                        "- a\n\nCo-Authored-By: Claude <noreply@anthropic.com>\n"
                ),
                Arguments.of(
                    "abbreviation and version number in the summary",
                    "build: pin the jar\n\nThe hooks run version 1.6.0 of the jar, e.g. in the commit-msg hook.\n\n" +
                        "- a\n"
                ),
                Arguments.of("summary of 25 words", "docs: fix a typo\n\n${words(25)}.\n\n- a\n"),
                Arguments.of(
                    "code span of three words counts as one",
                    "docs: fix a typo\n\n${words(24)} `gradle check --offline`.\n\n- a\n"
                )
            )

        @JvmStatic
        fun invalidMessages(): List<Arguments> =
            buildList {
                addAll(subjects())
                addAll(bodies())
                addAll(summaries())
            }

        private fun subjects(): List<Arguments> =
            listOf(
                Arguments.of("no type", "Name the state\n\n- a\n", listOf(form("Name the state"))),
                Arguments.of("unknown type", "feature: add a chart\n\n- a\n", listOf(form("feature: add a chart"))),
                Arguments.of(
                    "upper-case scope",
                    "fix(API): name it\n\n- a\n",
                    listOf("the scope of the subject 'fix(API): name it' does not match the pattern [a-z0-9-]+")
                ),
                Arguments.of(
                    "subject of 73 characters",
                    "docs: ${X66}x\n\n- a\n",
                    listOf("the subject has 73 characters, more than 72")
                ),
                Arguments.of(
                    "period at the end",
                    "docs: fix a typo.\n\n- a\n",
                    listOf("the subject ends with a period")
                ),
                Arguments.of("empty message", "# only a comment\n", listOf("the message is empty")),
                Arguments.of("no body", "docs: fix a typo\n", listOf(NO_BODY)),
                Arguments.of("no blank line", "docs: fix a typo\n- a\n", listOf(NO_BODY))
            )

        private fun bodies(): List<Arguments> =
            listOf(
                Arguments.of(
                    "six bullets",
                    "chore: tidy\n\n- a\n- b\n- c\n- d\n- e\n- f\n",
                    listOf("the body has 6 bullets, more than 5")
                ),
                Arguments.of(
                    "bullet of three lines",
                    "chore: tidy\n\n- a\n  b\n  c\n",
                    listOf("bullet 1 has more than 2 lines")
                ),
                Arguments.of(
                    "line of 73 characters",
                    "chore: tidy\n\n- ${"x".repeat(71)}\n",
                    listOf("line 3 has 73 characters, more than 72")
                ),
                Arguments.of("blank line between bullets", "chore: tidy\n\n- a\n\n- b\n", listOf(neither(4, ""))),
                Arguments.of(
                    "continuation without bullet",
                    "chore: tidy\n\n  a\n",
                    listOf(neither(3, "  a"), NO_BULLET)
                ),
                Arguments.of("asterisk bullet", "chore: tidy\n\n* a\n", listOf(neither(3, "* a"), NO_BULLET)),
                Arguments.of(
                    "trailers without a blank line before them",
                    "chore: tidy\n\nCo-Authored-By: Claude\n",
                    listOf("the summary does not end with a period", NO_BULLET_AFTER_SUMMARY)
                ),
                Arguments.of("second blank line before the bullets", "chore: tidy\n\n\n- a\n", listOf(neither(3, "")))
            )

        private fun summaries(): List<Arguments> =
            listOf(
                Arguments.of(
                    "summary of two sentences",
                    "docs: fix a typo\n\nThe README named the wrong task. It is fixed.\n\n- a\n",
                    listOf("the summary has 2 sentences, more than 1")
                ),
                Arguments.of(
                    "summary of 26 words",
                    "docs: fix a typo\n\n${words(26)}.\n\n- a\n",
                    listOf("the summary has 26 words, more than 25")
                ),
                Arguments.of(
                    "summary of three lines",
                    "docs: fix a typo\n\nThe README\nnamed the\nwrong task.\n\n- a\n",
                    listOf("the summary has 3 lines, more than 2")
                ),
                Arguments.of(
                    "summary without bullets",
                    "docs: fix a typo\n\nThe README named the wrong task.\n",
                    listOf(NO_BULLET_AFTER_SUMMARY)
                ),
                Arguments.of(
                    "summary and trailers without bullets",
                    "docs: fix a typo\n\nThe README named the wrong task.\n\nCo-Authored-By: Claude\n",
                    listOf(NO_BULLET_AFTER_SUMMARY)
                ),
                Arguments.of(
                    "summary without the blank line",
                    "docs: fix a typo\n\nThe README named the wrong task.\n- a\nb\n",
                    listOf(NO_BLANK_AFTER_SUMMARY, neither(5, "b"))
                ),
                Arguments.of(
                    "summary without a period",
                    "docs: fix a typo\n\nThe README named the wrong task\n\n- a\n",
                    listOf("the summary does not end with a period")
                ),
                Arguments.of(
                    "summary line of 73 characters",
                    "docs: fix a typo\n\nThe README named\n${"x".repeat(72)}.\n\n- a\n",
                    listOf("line 4 has 73 characters, more than 72")
                ),
                Arguments.of(
                    "blank line between the bullets after a summary",
                    "chore: tidy\n\nThe build was slow.\n\n- a\n\n- b\n",
                    listOf(neither(6, ""))
                )
            )

        private fun words(count: Int) =
            (1..count).chunked(13).joinToString("\n") { line -> line.joinToString(" ") { "w$it" } }

        private const val NO_BODY = "a blank line and at least one bullet must follow the subject"
        private const val NO_BULLET = "the body has no bullet"
        private const val NO_BULLET_AFTER_SUMMARY = "a blank line and at least one bullet must follow the summary"
        private const val NO_BLANK_AFTER_SUMMARY = "a blank line must separate the summary from the bullets"
    }
}
