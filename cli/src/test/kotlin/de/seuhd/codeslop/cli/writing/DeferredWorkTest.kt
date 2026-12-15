package de.seuhd.codeslop.cli.writing

import de.seuhd.codeslop.cli.catalog.Catalog
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/**
 * The rule `no-deferred-work` and its detector `deferrals`, on replies and reports of each form. A finding is a
 * passage that the hooks ask the agent about (ADR 019), so a plan or a step with a reason also gives a finding, which
 * the agent answers. The texts from earlier reviews stay as cases, and a quoted, done, or code text does not give a
 * finding.
 */
class DeferredWorkTest {
    private val rule = WritingRule.of(Catalog.bundled).single { it.id == "no-deferred-work" }

    private fun findings(
        text: String,
        kind: TextKind = TextKind.REPLY
    ): List<WritingFinding> =
        Writing(listOf(rule))
            .findings(Sources.markdown("reply", text.lines()).map { it.copy(kind = kind) })
            .onEach { assertThat(it.rule).isEqualTo("no-deferred-work") }

    private fun lines(
        text: String,
        kind: TextKind = TextKind.REPLY
    ): List<Int> = findings(text, kind).map { it.line }

    private fun quote(text: String): String = findings(text).single().message.substringBefore(" (no-deferred-work: ")

    @Test
    fun `asks about each item under a label with a form, and keeps the line of the label`() {
        val text =
            "Done: the parser.\n\nLeft for later:\n\n- the changelog entry\n- the tests are fast on main\n" +
                "- I did not update the glossary."

        assertThat(findings(text).map { it.line to it.label }).containsExactly(5 to 3, 6 to 3, 7 to 3)
        assertThat(lines(text, TextKind.REPORT)).containsExactly(5, 6, 7)
        assertThat(lines(text, TextKind.DOC)).isEmpty()
    }

    @Test
    fun `quotes the sentence as the writer wrote it, and an item with the name of its label`() {
        assertThat(quote("The parser is done.\n\nI'll fix `parse` in a [later PR](https://x.org/1)."))
            .isEqualTo("\"I'll fix `parse` in a [later PR](https://x.org/1).\"")
        assertThat(quote("I'll fix **the docs** in a later PR.")).isEqualTo("\"I'll fix **the docs** in a later PR.\"")
        assertThat(quote("**Next steps:**\n\n- the changelog entry"))
            .isEqualTo("\"the changelog entry\" under \"Next steps\"")
        assertThat(quote("## Remaining work\n\nThe docs and the tests.")).isEqualTo("\"Remaining work\"")
    }

    @Test
    fun `cuts a long quote at a space`() {
        val sentence = "I'll fix the docs in a later PR, " + "and the tests of the parser ".repeat(8) + "too."

        assertThat(quote(sentence)).hasSizeLessThanOrEqualTo(166).startsWith("\"I'll fix the docs").endsWith(" ...\"")
    }

    @Test
    fun `reads a heading, a bold label, and a sentence with a colon as the label of a list`() {
        val text =
            "## For a later session\n\n- the migration guide\n\n**Left for later:** the benchmark of the cache.\n\n" +
                "For the next PR: I have not checked the Windows build."

        assertThat(lines(text)).containsExactly(3, 5, 7)
    }

    @Test
    fun `reads a label with a colon after the bold or the heading, and keeps the item of a label in a list item`() {
        val text =
            "## Left for later:\n\n- the index page\n\n**For a later pull request**:\n\n- the sitemap\n\n" +
                "- **Two things are left for later:** the robots file\n\nShould I write them now?"

        assertThat(lines(text)).containsExactly(3, 7, 9)
    }

    @Test
    fun `finds the items of a label of a later pull request in a plan`() {
        val text =
            "Here is the plan for the parser.\n\n## First PR\n\n- the grammar\n- the tests\n\n## For a later PR\n\n" +
                "- the docs\n- the e2e tests"

        assertThat(lines(text)).containsExactly(10, 11)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "Follow-ups:\n\n- the export of the slides",
            "- **Follow-ups:** the same length as the first reply, without a summary.",
            "The CRM now has two tabs.\n\n**Follow-ups:**\n\n- the reminder emails to the leads\n- the call list",
            "For the next session:\n\n- the slides on testing\n- the exam questions",
            "Two tasks for the next session:\n\n- read chapter 3 of the book\n- bring the laptop"
        ]
    )
    fun `asks about a list of follow-ups or of the next session`(text: String) {
        assertThat(lines(text)).isNotEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "Next steps:", "Left for you:", "Still to do:", "Not done:", "Open items:", "TODO:", "## Remaining work",
            "## Out of scope", "Deferred:", "**Follow-up**"
        ]
    )
    fun `asks about each item of a list of a status`(label: String) {
        assertThat(lines("$label\n\n- the changelog entry\n- I did not update the glossary.")).containsExactly(3, 4)
    }

    @ParameterizedTest
    @ValueSource(strings = ["**Still open:**", "Left:"])
    fun `asks only about an item with a form under a label without one`(label: String) {
        assertThat(lines("$label\n\n- the changelog entry\n- I did not update the glossary.")).containsExactly(4)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "The remaining tests pass.",
            "Two TODO comments are in the source.",
            "The rename is out of scope.",
            "I didn't check the Windows build.",
            "We have not run the e2e tests yet.",
            "The analysis and the statistics are left.",
            "The cleanup is still left to do.",
            "The docs: not done yet.",
            "The migration is postponed.",
            "I'll add the plugin system in a future release."
        ]
    )
    fun `asks about a sentence with any form of a later time or of open work`(sentence: String) {
        assertThat(lines(sentence)).containsExactly(1)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "No passage leaves work of my task for later.",
            "None of these passages leaves work for later.",
            "Nothing is left for later.",
            "Neither of the follow-ups is mine.",
            "The list of next steps is the plan that you asked for, so it leaves no work for later.",
            "I checked each quoted passage, and no passage leaves work of my task for later.",
            "The two passages don't leave work of my task for later."
        ]
    )
    fun `does not give a finding of a sentence that means that no work is open, such as the answer to the question`(
        sentence: String
    ) {
        assertThat(lines(sentence)).isEmpty()
        assertThat(lines("No open items:\n\n- the changelog entry")).isEmpty()
        assertThat(lines("No, I'll fix it in a later PR.")).containsExactly(1)
    }

    @Test
    fun `marks a sentence, an item, or a heading that names a reason, which the hooks skip in an answer`() {
        val text =
            "The push of the later PR waits for your word.\n\nI'll fix the docs in a later PR.\n\n" +
                "Left for later:\n\n- the tag, which needs your decision\n- the index page"

        assertThat(findings(text).map { it.line to it.reason })
            .containsExactly(1 to true, 3 to false, 7 to true, 8 to false)
        assertThat(findings("## For a later PR, which waits for CI").map { it.reason }).containsExactly(true)
        assertThat(findings("## For a later PR").map { it.reason }).containsExactly(false)
    }

    @Test
    fun `does not give a finding of a layout without a form, and asks about a plan or the step of another person`() {
        val asked =
            listOf(
                "This is the plan for the import.\n\n## Remaining steps\n\n1. Read the old table.\n2. Write the rows.",
                "From your notes, this is the state of the thesis.\n\nStill to do:\n\n- the abstract\n- the poster",
                "The talk is ready.\n\nNot done:\n\n- the approval of the head of the group",
                "The board now has two lanes.\n\n**Still to do:** the cards without a label.\n\n**Done:** the others."
            )

        assertThat(lines("The window has two parts.\n\nLeft: the list of the files.\n\nRight: the text of the file."))
            .isEmpty()
        assertThat(asked.map(::lines)).allSatisfy { assertThat(it).isNotEmpty() }
    }

    @Test
    fun `does not read a label in a quotation, a GitHub alert, a code block, or a row of a table`() {
        val text =
            "> Left for later: the docs\n\n> [!NOTE]\n> Left for later: the export to PDF.\n\n" +
                "```markdown\nLeft for later:\n\n- the dark theme\n```\n\n    Left for later:\n    - the index\n\n" +
                "| Left for later: the docs |"

        assertThat(lines(text)).isEmpty()
    }

    @Test
    fun `does not give a finding of an item with a check mark, a struck item, or an item that is done or added`() {
        val text =
            "Left for later:\n\n- [x] the parser fix\n- [X] the help page\n- ~~the README section~~ done in a1b2c3\n" +
                "- the index page, fixed in d4e5f6\n- the sitemap, added in a1b2c3\n- [ ] the export to PDF\n" +
                "- the docs, not done yet\n- the tests, which aren't fixed"

        assertThat(lines(text)).containsExactly(8, 9, 10)
        assertThat(lines("- [x] I'll fix the docs in a later PR.\n- ~~I'll leave the tests for now.~~")).isEmpty()
    }

    @Test
    fun `does not give a finding of the text that a line of reported speech shows, up to the end of the shown text`() {
        val handover = "The last handover listed:\n\n**Left for later:**\n\n- the parser fix\n\nBoth are done."
        val file = "The new TODO.md reads:\n\n## For a later PR\n\n- the dark theme"
        val had =
            "The handover of the last session had this:\n\n**Left for later:**\n\n- the parser fix\n" +
                "- the README section\n\nI did both in this turn, in a1b2c3 and d4e5f6."
        val section =
            "The handover file of the last session has this section:\n\n## Left for later\n\n- the export to PDF"
        val second = "The issue says:\n\n## Plan\n\nThe parser first.\n\n## For a later PR\n\n- the docs"

        assertThat(listOf(handover, file, had, section, second).flatMap(::lines)).isEmpty()
        assertThat(lines("This is what I did not do:\n\nLeft for later:\n\n- the dark theme")).containsExactly(5)
    }

    @Test
    fun `ends the shown text at the next paragraph that is not a label, or after the nested items of a list item`() {
        val text =
            "The issue says:\n\nThe parser first.\n\nLeft for later:\n\n- the docs\n\nI checked the rest.\n\n" +
                "Left for later:\n\n- the tests"
        val nested = "- The handover had:\n  - Left for later: the docs\n- Left for later: the tests"
        val fact = "The issue says that the parser is done.\n\nLeft for later:\n\n- the dark theme"
        val before = "Left for later: the docs\n\nThe issue says:\n\n- the parser"
        val item =
            "The issue says:\n\nThe parser first.\n\n- the grammar\n\nLeft for later:\n\n- the docs"

        assertThat(lines(text)).containsExactly(13)
        assertThat(lines(before)).containsExactly(1)
        assertThat(lines(item)).isEmpty()
        assertThat(lines(nested)).containsExactly(3)
        assertThat(lines(fact)).containsExactly(5)
    }

    @Test
    fun `asks about an item or a list that names a reason, a reserved step, or running work too`() {
        val text =
            "Left for later:\n\n- the size of the cache, which is your decision\n- the push of the branch\n" +
                "- the review by the other session\n- the cleanup, which waits for the nightly build"
        val list = "Left for later:\n\n- the API docs"

        assertThat(lines(text)).containsExactly(3, 4, 5, 6)
        assertThat(lines("$list\n\nShould I write them now?")).containsExactly(3)
        assertThat(lines("Running now: the full build.\n\n$list\n\nI'll do the rest in a later session."))
            .containsExactly(5, 7)
        assertThat(lines("Left for later:\n\n- the release notes, on Dec 7\n- the summary table")).containsExactly(3, 4)
    }

    @Test
    fun `takes the nested items of a label in a list item, and not the next item at its level`() {
        val text =
            "- **Left for a later session:**\n  - the export of the slides\n  - the index page\n" +
                "- the table of the sizes"

        assertThat(lines(text)).containsExactly(2, 3)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "We can fix that in a later PR.",
            "I will fix that in the next PR.",
            "I'll fix the typo in a later commit.",
            "I'll leave the changelog entry for now.",
            "I'll fix that in a later PR.",
            "We will add the docs in a separate PR.",
            "I'm leaving the refactoring for now.",
            "I leave the docs for later.",
            "I've left the docs for later.",
            "We're moving the cleanup to a later release.",
            "I'm skipping the e2e tests for now.",
            "I have deferred the index page to a follow-up PR.",
            "I am going to fix the help text in a future version.",
            "The checks are done, and I'll also leave the sitemap for a later session.",
            "I left the old chart out for now, as in the first deck.",
            "I saved a note for later sessions.",
            "I'll fix the typo in a later version, as you asked.",
            "These steps are left for later:",
            "I'll leave the old flag as is for now.",
            "We will not add the docs in a separate PR.",
            "The docs will follow in a later PR.",
            "The docs can wait for a later session, once the API is stable.",
            "A later release should drop the old flag.",
            "In #41 we left the docs for a later PR, and #43 added them.",
            "The tag goes in a later commit, after CI is green.",
            "No test fails, and I will fix the docs in a later PR.",
            "None of the tests fail, so the docs follow in a later PR."
        ]
    )
    fun `asks about a sentence in any person or tense, also with a reason or a negation`(sentence: String) {
        val finding = findings("The parser is done.\n\n$sentence").single()

        assertThat(finding.line to finding.label).isEqualTo(3 to null)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "Issue #12 says that the export is left for a later release.",
            "The old notes of the release say that the export was left for a later release, and 2.0 added it.",
            "The commit message says 'the cleanup is left for later'.",
            "The name of the test is `leaves the docs for a later session`.",
            "The title of the issue is \"I'll fix it in a later version\".",
            "The fix is merged and goes out with the next release.",
            "I'll add the date to the log with the next commit.",
            "The maintainer replied that we will fix it in a later PR.",
            "The maintainer answered: we will fix it in a later release.",
            "The PR template has this line: We will add the tests in a later PR.",
            "The issue *We will fix it in a later release* is open.",
            "The issue _I'll fix it in a later PR_ is open.",
            "The issue is titled *Defer the cache to a later release*.",
            "Issue #12 reports that the export is left for a later release.",
            "Issue #12 explains that the export is left for a later release.",
            "The comment of the reviewer: the docs go in a later PR.",
            "> We will fix it in a later PR.",
            "The PR template has these lines:\n\n- We will add the tests in a later PR.",
            "**Left for later:**\n\n- the parser fix, added in a1b2c3\n- the README section, added in d4e5f6"
        ]
    )
    fun `does not give a finding of reported speech, a quotation, code, italics, a done item, or a text without a form`(
        text: String
    ) {
        assertThat(lines(text)).isEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "Here is the draft of the email:\n\nDear Ana, we will send the slides in a later session.",
            "The PR description:\n\n## Summary\n\nThe parser.\n\nWe will add the docs in a later PR.",
            "The text of the comment: we will add the docs in a later PR."
        ]
    )
    fun `does not give a finding of a sentence after a line that names a text`(text: String) {
        assertThat(lines(text)).isEmpty()
    }

    @Test
    fun `finds a sentence in a list after a line with a colon that does not report words of another text`() {
        assertThat(lines("The checks are done:\n\n- I'll fix the typo in a later version.")).containsExactly(3)
    }

    @Test
    fun `asks about the items under a heading with a form, and not about the text of a GitHub alert`() {
        val text =
            "## I'll leave the docs for later\n\n- I'll leave the index page for later.\n" +
                "- **I'll leave a known cause for later.** I listed it and did not fix it.\n\n" +
                "> [!TIP]\n> I'll leave the export for later."

        assertThat(lines(text)).containsExactly(3, 4)
    }

    @Test
    fun `asks about a sentence with a form before the label in the paragraph of the label`() {
        assertThat(lines("I'll fix the docs in a later PR. Next steps:\n\n- the tests")).containsExactly(1, 3)
        assertThat(lines("The parser is done. Next steps:\n\n- the tests")).containsExactly(3)
    }

    @Test
    fun `reports an item that is also a sentence with a form once`() {
        assertThat(lines("Left for later:\n\n- I did not delete the old files, and I'll leave them for later"))
            .containsExactly(3)
    }
}
