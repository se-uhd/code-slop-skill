package de.seuhd.codeslop.cli.review

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource

/**
 * The findings in the reports of `variants/review/`. The review of code-slop 2026-12_rev3 is a full review, the review
 * of its fix is a short review, and pass 2 of the SSH key scan in seuhd-infra is a follow-up. The findings about the
 * Mac agent of seuhd-infra quote their evidence in fenced blocks. `variants/review/cases/` holds the cases of the
 * reviews of 2026-12-23, each with an open finding where a parser of lines could miss it, or a control without such a
 * place.
 */
class ReportIssuesTest {
    private fun text(name: String): String =
        checkNotNull(javaClass.getResource("/variants/review/$name.md.txt")).readText()

    private fun report(name: String): ReportIssues = ReportIssues.ofReport(text(name))

    private fun ReportIssues.rows(): List<String> = problems.map { "${it.kind}@${it.line}" }

    @Test
    fun `reads the findings of section 3 of a full review, and none of sections 6 and 8`() {
        val report = report("full-code-slop-rev3")

        assertThat(report.problems).isEmpty()
        assertThat(report.issues.map { it.id }).containsExactly("I1", "I2", "I3", "I4", "I5", "I6", "I7", "I8", "I9")
        assertThat(report.issues.first().severity).isEqualTo("major")
        assertThat(
            report.issues
                .first { it.id == "I4" }
                .places
                .map { it.toString() }
        ).containsExactly(
            "cli/src/main/kotlin/de/seuhd/codeslop/cli/checks/comments/LongCommentLines.kt:25-27",
            "cli/src/main/kotlin/de/seuhd/codeslop/cli/checks/comments/CommentExtractor.kt:139-162"
        )
    }

    @Test
    fun `reads the lines of a short review in bold`() {
        val report = report("short-code-slop-loop")

        assertThat(report.problems).isEmpty()
        assertThat(report.issues.map { listOf(it.id, it.severity, it.state, it.places.size) })
            .containsExactly(listOf("I1", "minor", "open", 3), listOf("I2", "minor", "open", 1))
    }

    @Test
    fun `reads the status of each finding of a follow-up, whose section 3 ends only at the heading 4`() {
        val text = text("verify-seuhd-infra-keys")

        val without = ReportIssues.ofReport(text)
        val report = ReportIssues.ofReport(text.replace("## 6.", "## 4. Deterministic checks\n\nNone.\n\n## 6."))

        assertThat(without.rows()).containsExactly("$HEADING@128", "$HEADING@132")
        assertThat(report.problems).isEmpty()
        assertThat(report.issues.groupingBy { it.state }.eachCount())
            .containsEntry(ReportIssues.CLOSED, 7)
            .containsEntry(ReportIssues.CLOSED_IN_PART, 4)
            .containsEntry(ReportIssues.OPEN, 7)
        assertThat(
            report.issues
                .first { it.id == "I11" }
                .places
                .map { it.toString() }
        ).containsExactly("doc/infra-bot.md", "mac/keys.md:54")
    }

    @Test
    fun `skips fenced blocks, refuses a second line of a field, and reads a root file without a dot`() {
        val text = text("fenced-seuhd-infra-mac")

        val report = ReportIssues.ofReport(text)
        val single = ReportIssues.ofReport(text.replace("\n- Status: closed\n", "\n"))

        assertThat(report.rows()).containsExactly("duplicate-issue-field@46")
        assertThat(report.issues.map { listOf(it.id, it.severity, it.state, "${it.places.single()}") }).containsExactly(
            listOf("I1", "major", "open", "mac/install.sh:40"),
            listOf("I2", "critical", "open", "mac/keys.sh:12-18")
        )
        assertThat(single.problems).isEmpty()
        assertThat(single.issues.map { listOf(it.id, it.state, "${it.places.single()}") }).containsExactly(
            listOf("I1", "open", "mac/install.sh:40"),
            listOf("I2", "open", "mac/keys.sh:12-18"),
            listOf("I3", "open", "Makefile:12")
        )
    }

    @Test
    fun `reads the places of a Files line without a value from the list items below it`() {
        val text =
            "## 3. Issues\n\n### I1. A\n\n- Severity: minor\n- Files:\n  - `a.kt:1`, the first\n  - `b.kt:2-3`\n" +
                "- Status: open\n\n## 4. Checks\n"

        val nested = ReportIssues.ofReport(text)
        val paragraph =
            ReportIssues.ofReport("## 3. Issues\n\n### I1. A\n\n**Severity:** minor\n**Files:**\n**Status:** open\n")

        assertThat(nested.problems).isEmpty()
        assertThat(
            nested.issues
                .single()
                .places
                .map { it.toString() }
        ).containsExactly("a.kt:1", "b.kt:2-3")
        assertThat(paragraph.rows()).containsExactly("incomplete-issue@6")
    }

    @Test
    fun `reads section 3 by its number, whatever the words of its heading`() {
        val current =
            "# Review\n\n## 3. Issues\n\n### I1. A command runs a name from the input\n\n" +
                "- Severity: critical\n- Files: `a.sh:3`\n- Status: open\n\n## 4. Checks\n\nNone.\n"
        val other = current.replace("## 3. Issues\n", "## 3. Defects of the change\n")

        val reports = listOf(current, other).map(ReportIssues::ofReport)

        assertThat(reports).allSatisfy { assertThat(it.problems).isEmpty() }
        assertThat(reports[1].issues).isEqualTo(reports[0].issues).hasSize(1)
    }

    @Test
    fun `reads only the headings with an ID I and a number as findings, and refuses the others with their lines`() {
        val issue = "\n\n- Severity: minor\n- Files: `a.sh:3`\n- Status: open\n\n"
        val text = "## 3. Issues\n\n### X1. Other$issue### I2. New$issue### I. Plain$issue## 4. Checks\n"

        val report = ReportIssues.ofReport(text)

        assertThat(report.rows()).containsExactly(
            "$HEADING@3",
            "$FIELD@5",
            "$FIELD@6",
            "$FIELD@7",
            "$HEADING@15",
            "$FIELD@17",
            "$FIELD@18",
            "$FIELD@19"
        )
        assertThat(report.problems.first().message).contains("### X1. Other")
        assertThat(report.issues.map { it.id }).containsExactly("I2")
    }

    @Test
    fun `refuses a finding under a heading in another form, and a heading that would end section 3 early`() {
        val issue = "\n\n- Severity: major\n- Files: `a.sh:3`\n- Status: open\n\n"
        val stray = listOf(HEADING, FIELD, FIELD, FIELD)
        val forms =
            mapOf(
                "### F1. Old prefix" to stray,
                "### I1: Colon" to stray,
                "### I1 - Dash" to stray,
                "### I1.\nThe title on the next line" to stray,
                "#### I1. Deep" to stray,
                "   ### I1. Indented, which CommonMark reads as a heading ###" to emptyList(),
                "### **I1.** Bold" to stray,
                "### robustness-1. Reviewer" to stray,
                "### Major\n\n#### I1. Grouped by severity" to listOf(HEADING) + stray,
                "### The sync hangs" to stray,
                "## Output\n\n### I1. After a heading" to listOf(HEADING),
                "# Notes\n\n### I1. After a title" to listOf(HEADING)
            )

        val kinds =
            forms.mapValues { [form, _] ->
                ReportIssues.ofReport("## 3. Issues\n\n$form$issue## 4. Checks\n").problems.map { it.kind }
            }

        assertThat(kinds).isEqualTo(forms)
    }

    @Test
    fun `ends the body of a finding at any heading, so that a later finding cannot hide in it`() {
        val closed = "### I1. Closed\n\n- Severity: minor\n- Files: `b.sh:1`\n- Status: closed\n\n"
        val open = "\n\n- Severity: major\n- Files: `a.sh:3`\n- Status: open\n\n"
        val forms = listOf("#### I2. Deep", "#### The second issue", "###### I2. Deeper", "##")

        val reports = forms.map { ReportIssues.ofReport("## 3. Issues\n\n$closed$it$open## 4. Checks\n") }

        assertThat(reports).allSatisfy {
            assertThat(it.rows()).containsExactly("$HEADING@9", "$FIELD@11", "$FIELD@12", "$FIELD@13")
            assertThat(it.issues.map { issue -> "${issue.id} ${issue.state}" }).containsExactly("I1 closed")
        }
    }

    @Test
    fun `ends section 3 only at the heading 4, and refuses a second heading 4 that would end it at a quoted line`() {
        val closed = "## 3. Issues\n\n### I1. A\n\n- Severity: minor\n- Files: `b.sh:1`\n- Status: closed\n\n"
        val open = "### I2. B\n\n- Severity: major\n- Files: `a.sh:3`\n- Status: open\n\n"

        val later = ReportIssues.ofReport("$closed## 5. Outside the diff\n\n$open## 4. Checks\n")
        val again = ReportIssues.ofReport("$closed## 4. Checks\n\n$open## 4. Checks\n")

        assertThat(later.issues.map { "${it.id} ${it.state}" }).containsExactly("I1 closed", "I2 open")
        assertThat(later.rows()).containsExactly("$HEADING@9")
        assertThat(again.issues.map { "${it.id} ${it.state}" }).containsExactly("I1 closed")
        assertThat(again.rows()).containsExactly("$HEADING@17")
    }

    @Test
    fun `refuses a fence that no line closes, also one that its list item ends, with the line of the fence`() {
        val text =
            "# Review\n\n## 3. Issues\n\n### I1. A\n\n- Severity: minor\n- Files: `b.sh:1`\n- Status: closed\n" +
                "- Evidence:\n\n```text\nexit 1\n\n### I2. B\n\n- Severity: major\n- Files: `a.sh:3`\n" +
                "- Status: open\n\n## 4. Checks\n"

        val unclosed = ReportIssues.ofReport(text)
        val closed = ReportIssues.ofReport(text.replace("exit 1\n", "exit 1\n```\n"))
        val item =
            ReportIssues.ofReport(
                "## 3. Issues\n\n### I1. A\n\n- Severity: minor\n- Files: `b.sh:1`\n- Status: open\n- Evidence:\n" +
                    "  ```text\n  exit 1\n## Output\n\n## 4. Checks\n"
            )

        assertThat(unclosed.rows()).containsExactly("unclosed-fence@12")
        assertThat(closed.problems).isEmpty()
        assertThat(closed.issues.map { "${it.id} ${it.state}" }).containsExactly("I1 closed", "I2 open")
        assertThat(item.rows()).containsExactly("unclosed-fence@9", "$HEADING@11")
    }

    @Test
    fun `names a missing line, an unknown severity or status, a second finding of an ID, and a missing section`() {
        val text =
            "## 3. Issues\n\n### I1. A\n\n- Severity: major\n- Files: `a.kt:1`\n\n" +
                "### I2. B\n\n- Severity: high\n- Files: `a.kt:2`\n- Status: open\n\n" +
                "### I3. C\n\n- Severity: minor\n- Files: `a.kt:3`\n- Status: done\n\n" +
                "### I3. D\n\n- Severity: minor\n- Files: `a.kt:4`\n- Status: open\n"

        val problems = ReportIssues.ofReport(text).problems.map { it.message }
        val rows = ReportIssues.ofReport(text).rows()
        val missing = ReportIssues.ofReport("# Review\n").rows()
        val twice = ReportIssues.ofReport(text.replace("- Status: done", "- Status: open")).rows()
        val unnamed = ReportIssues.ofReport(text.replace("`a.kt:2`", "the parser"))

        assertThat(rows).containsExactly("incomplete-issue@3", "unknown-severity@10", "unknown-status@18")
        assertThat(problems[0]).contains("I1", "Status")
        assertThat(problems[1]).contains("I2", "high")
        assertThat(problems[2]).contains("I3", "done")
        assertThat(ReportIssues.ofReport(text.replace("done", "<b>open</b>")).rows()).isEqualTo(rows)
        assertThat(missing).containsExactly("report-without-issues@null")
        assertThat(twice.last()).isEqualTo("duplicate-issue-id@20")
        assertThat(unnamed.rows()).containsExactly("incomplete-issue@3", "incomplete-issue@11", "unknown-status@18")
        assertThat(unnamed.problems[1].message).contains("I2", "the parser")
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(
        delimiter = '|',
        value = [
            "real-diff-then-heading | I1 closed, I2 open |",
            "real-diff-last | I1 closed |",
            "real-diff-longer-fence | I1 closed, I2 open |",
            "inline-fence-start | I1 closed, I2 open |",
            "fence-backtick-info | I1 closed, I2 open |",
            "indented-code-fence | I1 closed, I2 open |",
            "fence-inline-at-start | I1 closed, I2 open |",
            "fence-indented-close | I1 closed, I2 open |",
            "four-space-close-only | I1 open |",
            "list-fence-nested | I1 closed, I2 open |",
            "control-heading | I1 closed, I2 open |",
            "template | I1 closed, I2 open |",
            "bold-paragraph | | duplicate-issue-field@21, duplicate-issue-field@22, duplicate-issue-field@23",
            "bold-paragraph-short | | duplicate-issue-field@21, duplicate-issue-field@22, duplicate-issue-field@23",
            "list-item-flat | | duplicate-issue-field@19, duplicate-issue-field@20, duplicate-issue-field@21",
            "list-item-nested | | duplicate-issue-field@19, duplicate-issue-field@20, duplicate-issue-field@21",
            "field-repeat-in-body | | duplicate-issue-field@21, duplicate-issue-field@22, duplicate-issue-field@23",
            "nbsp-heading | | duplicate-issue-field@21, duplicate-issue-field@22, duplicate-issue-field@23",
            "numbered-list | | duplicate-issue-field@20, duplicate-issue-field@21, duplicate-issue-field@22",
            "html-heading | | duplicate-issue-field@21, duplicate-issue-field@22, duplicate-issue-field@23",
            "item-continuation | | duplicate-issue-field@19, duplicate-issue-field@20, duplicate-issue-field@21",
            "bold-hardbreak-indented | | duplicate-issue-field@20, duplicate-issue-field@21, duplicate-issue-field@22",
            "numbered-backslash | | duplicate-issue-field@20, duplicate-issue-field@21, duplicate-issue-field@22",
            "underscore-bold-fields | | duplicate-issue-field@21, duplicate-issue-field@22, duplicate-issue-field@23",
            "underscore-before-colon | | duplicate-issue-field@21, duplicate-issue-field@22, duplicate-issue-field@23",
            "stars-before-colon | | duplicate-issue-field@21, duplicate-issue-field@22, duplicate-issue-field@23",
            "italic-star | | duplicate-issue-field@21, duplicate-issue-field@22, duplicate-issue-field@23",
            "italic-underscore | | duplicate-issue-field@21, duplicate-issue-field@22, duplicate-issue-field@23",
            "italic-colon-inside | | duplicate-issue-field@21, duplicate-issue-field@22, duplicate-issue-field@23",
            "heading-underscore-before-colon | I1 open |",
            "heading-underscore-values | I1 open |",
            "heading-stars-before-colon | I1 open |",
            "heading-italic-colon-inside | I1 open |",
            "heading-italic-underscore-colon-inside | I1 open |",
            "heading-bold-italic | I1 open |",
            "heading-bold-italic-colon-inside | I1 open |",
            "heading-bold-italic-underscore | I1 open |",
            "heading-bold-italic-mixed | I1 open |",
            "wrapped-field-name | I2 open | duplicate-issue-field@19",
            "full-item-continuation | | field-outside-issue@14, field-outside-issue@15, field-outside-issue@16",
            "full-underscore-bold | | field-outside-issue@15, field-outside-issue@16, field-outside-issue@17",
            "blockquote-heading | | unrecognized-issue-heading@19, duplicate-issue-field@21, " +
                "duplicate-issue-field@22, duplicate-issue-field@23",
            "html-comment | I1 closed | unrecognized-issue-heading@20, field-outside-issue@22, " +
                "field-outside-issue@23, field-outside-issue@24",
            "quoted-h2-numbered | I1 closed, I2 open | unrecognized-issue-heading@20",
            "quoted-h2-unnumbered | I1 closed, I2 open | unrecognized-issue-heading@20",
            "numbered-h2-quoted | I1 closed, I2 open | unrecognized-issue-heading@21",
            "numbered-h2-year | I1 closed, I2 open | unrecognized-issue-heading@19",
            "setext-h1 | I1 closed | unrecognized-issue-heading@19, field-outside-issue@22, field-outside-issue@23, " +
                "field-outside-issue@24",
            "setext-h2 | I1 closed | unrecognized-issue-heading@19, field-outside-issue@22, field-outside-issue@23, " +
                "field-outside-issue@24",
            "six-hashes | I1 closed | unrecognized-issue-heading@9, field-outside-issue@11, field-outside-issue@12, " +
                "field-outside-issue@13",
            "six-hashes-in-body | I1 closed | unrecognized-issue-heading@11, field-outside-issue@13, " +
                "field-outside-issue@14, field-outside-issue@15",
            "empty-h2 | I1 closed | unrecognized-issue-heading@9, field-outside-issue@11, field-outside-issue@12, " +
                "field-outside-issue@13",
            "bold-paragraph-first | I1 closed | field-outside-issue@15, field-outside-issue@16, field-outside-issue@17",
            "status-in-prose | | field-outside-issue@5",
            "unclosed-in-scope | | report-without-issues@null, unclosed-fence@5",
            "unclosed-in-section-2 | | report-without-issues@null, unclosed-fence@5",
            "unclosed-comment-in-scope | | report-without-issues@null, unrecognized-issue-heading@9, " +
                "unrecognized-issue-heading@13, unrecognized-issue-heading@15, field-outside-issue@17, " +
                "field-outside-issue@18, field-outside-issue@19, unrecognized-issue-heading@21",
            "unclosed-in-section-3 | I1 open | unclosed-fence@15",
            "unclosed-in-section-7 | I1 open | unclosed-fence@15",
            "empty-section | |",
            "list-only | |",
            "table-only | |"
        ]
    )
    fun `reads the headings, the lists, and the code blocks of each case as CommonMark does`(
        case: String,
        issues: String?,
        problems: String?
    ) {
        val report = report("cases/$case")

        assertThat(report.issues.map { "${it.id} ${it.state}" }).isEqualTo(issues?.split(", ").orEmpty())
        assertThat(report.rows()).isEqualTo(problems?.split(", ").orEmpty())
    }

    @ParameterizedTest
    @CsvSource(
        "*, major",
        "`, major",
        "<b>, major",
        "'<br\n/>', major",
        "<!--, incomplete-issue@3",
        "](>x<Severity, incomplete-issue@3"
    )
    fun `reads a line with a field name and 100,000 marks after it`(
        markup: String,
        expected: String
    ) {
        val severity = "Severity${markup.repeat(LONG)}: major"
        val report = ReportIssues.ofReport("## 3. Issues\n\n### I1. A\n\n$severity\nFiles: a.kt:1\nStatus: open\n")

        assertThat(report.issues.map { it.severity } + report.rows()).containsExactly(expected)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "%s: %s",
            "**%s:** %s",
            "__%s__: %s",
            "`%s:` %s",
            "`%s`: %s",
            "``%s:`` %s",
            "**`%s:`** %s",
            "* `%s`: %s",
            "- [ ] %s: %s",
            "- [x] **%s:** %s",
            "\u00a0%s: %s",
            "<b>%s:</b> %s",
            "<b>%s</b>: %s",
            "<B>%s:</B> %s",
            "<b style=\"color:red\">%s:</b> %s",
            "%s&#58; %s",
            "%s\\: %s",
            "**%s:**%s",
            "**%s:**\u00a0%s",
            "`%s:`%s",
            "<b>%s:</b>%s",
            "<b>%s</b>:<br>%s",
            "- **%s** : %s",
            "<b title=\"a>b\">%s:</b> %s",
            "%s<!-- a > b -->: %s",
            "` %s: ` %s",
            "[%s](#v): %s",
            "[%s][v]: %s",
            "&nbsp;%s: %s",
            "~~%s~~: %s",
            "%s&#058; %s",
            "\\- %s: %s",
            "\\*\\*%s:\\*\\* %s",
            "**`%s`**: %s",
            "%s&#x3a; %s",
            "%s&colon; %s",
            "- [X] %s: %s",
            "%s: %s.",
            "- **%s**\u00a0: %s",
            "<b title='a>b'>%s:</b> %s",
            "&#160;%s: %s",
            "%s:<b title=\"b.kt>c.kt\"></b> %s",
            "[%s](https://a.b/c_(d) \"e)\"): %s",
            "[%s](<#a(b>): %s",
            "[%s]( #v 'e' ): %s",
            "[%s](#v (e)): %s"
        ]
    )
    fun `reads a field with markup around its name, in a finding and outside each finding`(form: String) {
        val fields = listOf("Severity" to "major", "Files" to "a.kt:1", "Status" to "open")
        val lines = fields.joinToString("\n") { [name, value] -> form.format(name, value) }
        val finding = ReportIssues.ofReport("## 3. Issues\n\n### I1. Title\n\n$lines\n")
        val report = ReportIssues.ofReport("## 3. Issues\n\n### I1. Title\n\n$lines\n\n**I2. Title**\n\n$lines\n")

        assertThat(finding.rows()).isEmpty()
        assertThat(finding.issues)
            .containsExactly(ReportIssue("I1", "Title", "major", listOf(Place("a.kt", 1)), ReportIssues.OPEN))
        assertThat(report.issues).isEmpty()
        assertThat(report.rows()).containsExactly("$REPEATED@11", "$REPEATED@12", "$REPEATED@13")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "`Status: 200 on each request.`",
            "`Status:200` too.",
            "`*Severity:* major` is a field.",
            "`Severity:`, `Files:`, and `Status:`, in this order.",
            "`Files`:; `Status`:.",
            "![Status](https://ci/b.svg): the build passes.",
            "The build is green --> Status: closed",
            "[Status: 200] is the first line of the answer.",
            "The type is\nFiles<String\nand more.",
            "It reads a List<String,\nand logs the pair 3 -> Status: 200.",
            "The pair is n <m and\n3 -> Status: 200.",
            "The type is <std::string\nand> Status: 200.",
            "The tag is <b c=`x`\nd> Status: 200.",
            "Status `<b class=\"x\">`: is refused.",
            "Status `<!--` starts a comment, and\n`-->`: ends it.",
            "Text with a ` mark\n200` Status: 200 on each request."
        ]
    )
    fun `reads an image, a name after text, and a code span with a value or before a mark as prose`(line: String) {
        val report = ReportIssues.ofReport("## 3. Issues\n\n$line\n")

        assertThat(report.rows()).isEmpty()
    }

    @Test
    fun `reads a path that starts with underscores, the files below a bold name, and a last field before more text`() {
        val report =
            ReportIssues.ofReport(
                "## 3. Issues\n\n### I1. A\n\n__Severity:__minor\n" +
                    "Files:__init__.py:3 (`<!--`), b.kt:1\nStatus: *open*\nIt ends at `-->`.\n\n" +
                    "### I2. B\n\n- **Severity:** major\n- **Files:**\n  - src/\\_\\_init__.py:3\n  - b.kt\n" +
                    "- **Status:** closed\n\n### I3. C\n\nSeverity: major\nFiles\\: src/\\_\\_init__.py:1,\n" +
                    "  src/\\_\\_a__.py:2, `<n`, <!-- b.kt:1,\n  c.kt:1 --> `a\\_b.kt`\n" +
                    "  [Status](#v): open <!-- n\n  2 -->\nIt ends at `n > 0`.\n"
            )

        assertThat(report.rows()).isEmpty()
        assertThat(report.issues).containsExactly(
            ReportIssue("I1", "A", "minor", listOf(Place("__init__.py", 3), Place("b.kt", 1)), ReportIssues.OPEN),
            ReportIssue("I2", "B", "major", listOf(Place("src/__init__.py", 3), Place("b.kt")), "closed"),
            ReportIssue(
                "I3",
                "C",
                "major",
                listOf(Place("n"), Place("a"), Place("_b.kt"), Place("src/__init__.py", 1), Place("src/__a__.py", 2)),
                "open"
            )
        )
    }

    @ParameterizedTest
    @ValueSource(
        strings = ["`<!--`", "\\<!--", "``<!--``", "`a\n  b <!--`", "``` and `<!--`", "`a```<!--`", "`<b\n  c>`"]
    )
    fun `reads the files after a mark or a tag in a code span and after an escaped mark`(mark: String) {
        val fields = "Severity: major\nFiles: a.kt:1 ($mark), b.kt:3\nStatus: open\nIt ends at -->."
        val report = ReportIssues.ofReport("## 3. Issues\n\n### I1. A\n\n$fields\n")

        assertThat(report.issues.flatMap { it.places }).contains(Place("a.kt", 1), Place("b.kt", 3))
    }

    @ParameterizedTest
    @ValueSource(strings = ["[Status](#v): open", "Status<!-- a > b -->: open", "Status&#58; open", "Status: open"])
    fun `refuses a finding with two statuses in one line`(status: String) {
        val fields = "Severity: major\nFiles: a.kt:1\n$status, not Status: closed"

        assertThat(ReportIssues.ofReport("## 3. Issues\n\n### I1. A\n\n$fields\n").rows())
            .containsExactly("unknown-status@7")
    }

    @ParameterizedTest
    @CsvSource(
        "**I2. A** <!-- a | -->",
        "**I2. A ` b** | `c`",
        "**I2. A** <b title=\"a | \">c</b>",
        "**I2. A** [b](c \"a | \")",
        "**I2. A** `a | b`",
        delimiter = '|'
    )
    fun `refuses the fields that markup from an earlier line covers`(
        before: String,
        after: String
    ) {
        val fields = "Severity\\: major\n[Files](#v): a.kt:1\nStatus: open"
        val report = ReportIssues.ofReport("## 3. Issues\n\n$before\n$fields\n$after\n")

        assertThat(report.rows()).containsExactly("$FIELD@4", "$FIELD@5", "$FIELD@6")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "**I2. A** <b\nclass=\"x\">Status:</b> open",
            "**I2. A** <x-b id=a\nhidden>Status:</x-b> open",
            "**I2. A** <b title=\"a\nb > c\">Status:</b> open",
            "**I2. A** <!--\na > b -->Status: open",
            "**I2. A**\nStatus<!-- a > b\n-->: open",
            "**I2. A**\nStatus<b\nclass=\"x\"></b>: open",
            "**I2. A**\nStatus<b\nclass=\"x\"></b><!-- a\n-->: open",
            "**I2. A**\nStatus\n: open",
            "**I2. A**\n`Status`\n: open"
        ]
    )
    fun `refuses a field that goes over a line end or starts after a tag that does`(lines: String) {
        val paragraph = ReportIssues.ofReport("## 3. Issues\n\n$lines\nFiles: a.kt:1\n")
        val block = ReportIssues.ofReport("## 3. Issues\n\n<div>\n$lines\nFiles: a.kt:1\n</div>\n")
        val next = 3 + lines.lines().size

        assertThat(paragraph.rows()).containsExactly("$FIELD@4", "$FIELD@$next")
        assertThat(block.rows()).containsExactly("$FIELD@5", "$FIELD@${next + 1}")
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "<b class=\"x\">Status:</b> open",
            "<b title=\"a>b\">Status</b>: open",
            "class=\"x\">Status: open",
            "``Status:`` open",
            "__Status:__ open",
            "Status&#058; open",
            "Status&#x3a; open",
            "Status&colon; open",
            "Status\\: open",
            "Status<!-- a > b -->: open",
            "The finding I2 is still open. Status: open",
            "Status\u00a0: open",
            "`**Status**`: open",
            "`<b>Status</b>`<br\n/>: open"
        ]
    )
    fun `refuses a field in an HTML block`(line: String) {
        val report = ReportIssues.ofReport("## 3. Issues\n\n<div>\n$line\n</div>\n")

        assertThat(report.rows()).containsExactly("$FIELD@4")
    }

    @Test
    fun `refuses a heading after a comment between two backticks of an HTML block`() {
        val report = ReportIssues.ofReport("## 3. Issues\n\n<div>\nSee ` <!-- a\n-->### I1. A `\n</div>\n")

        assertThat(report.rows()).containsExactly("$HEADING@5")
    }

    @ParameterizedTest
    @ValueSource(strings = ["<p>Files that the run wrote: 3</p>", "<p>LogFiles: 3</p>", "<p>Files <a\nid>a</a></p>"])
    fun `reads a line of an HTML block without a colon after the field name as prose`(line: String) {
        val report = ReportIssues.ofReport("## 3. Issues\n\n<div>\n$line\n</div>\n")

        assertThat(report.rows()).isEmpty()
    }

    private companion object {
        const val REPEATED = "duplicate-issue-field"
        const val FIELD = "field-outside-issue"
        const val HEADING = "unrecognized-issue-heading"
        const val LONG = 100_000
    }
}
