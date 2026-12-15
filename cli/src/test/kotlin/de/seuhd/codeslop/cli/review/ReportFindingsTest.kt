package de.seuhd.codeslop.cli.review

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText

/**
 * The findings in the reports of `variants/review/`. The review of code-slop 2026-12_rev3 is a full review, the review
 * of its fix is a short review, and pass 2 of the SSH key scan in seuhd-infra is a verification pass. The findings
 * about the Mac agent of seuhd-infra quote their evidence in fenced blocks.
 */
class ReportFindingsTest {
    private fun report(name: String): ReportFindings =
        ReportFindings.ofReport(checkNotNull(javaClass.getResource("/variants/review/$name.md.txt")).readText())

    @Test
    fun `reads the findings of section 3 of a full review, and none of sections 6 and 8`() {
        val report = report("full-code-slop-rev3")

        assertThat(report.problems).isEmpty()
        assertThat(report.findings.map { it.id }).containsExactly("F1", "F2", "F3", "F4", "F5", "F6", "F7", "F8", "F9")
        assertThat(report.findings.first().severity).isEqualTo("major")
        assertThat(
            report.findings
                .first { it.id == "F4" }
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
        assertThat(report.findings.map { "${it.id} ${it.severity} ${it.state} ${it.places.size}" })
            .containsExactly("F1 minor open 3", "F2 minor open 1")
    }

    @Test
    fun `reads the states of a verification pass`() {
        val report = report("verify-seuhd-infra-keys")

        assertThat(report.problems).isEmpty()
        assertThat(report.findings.groupingBy { it.state }.eachCount())
            .containsEntry(ReportFindings.CLOSED, 7)
            .containsEntry(ReportFindings.CLOSED_IN_PART, 4)
            .containsEntry(ReportFindings.OPEN, 7)
        assertThat(
            report.findings
                .first { it.id == "F11" }
                .places
                .map { it.toString() }
        ).containsExactly("doc/infra-bot.md", "mac/keys.md:54")
    }

    @Test
    fun `skips fenced blocks, takes the first line of each field, and reads a root file without a dot`() {
        val report = report("fenced-seuhd-infra-mac")

        assertThat(report.problems).isEmpty()
        assertThat(report.findings.map { "${it.id} ${it.severity} ${it.state} ${it.places.single()} ${it.ids}" })
            .containsExactly(
                "F1 major open mac/install.sh:40 [robustness-1]",
                "F2 critical open mac/keys.sh:12-18 [robustness-2]",
                "F3 major open Makefile:12 [safety-and-security-1]"
            )
    }

    @Test
    fun `names a missing line, an unknown severity or state, a second finding of an ID, and a missing section`() {
        val text =
            "## 3. Findings\n\n### F1. A\n\n- Severity: major\n- Files: `a.kt:1`\n\n" +
                "### F2. B\n\n- Severity: high\n- Files: `a.kt:2`\n- Status: open\n\n" +
                "### F3. C\n\n- Severity: minor\n- Files: `a.kt:3`\n- Status: done\n\n" +
                "### F3. D\n\n- Severity: minor\n- Files: `a.kt:4`\n- Status: open\n"

        val problems = ReportFindings.ofReport(text).problems

        assertThat(problems).hasSize(3)
        assertThat(problems[0]).contains("F1", "Status")
        assertThat(problems[1]).contains("F2", "high")
        assertThat(problems[2]).contains("F3", "done")
        assertThat(ReportFindings.ofReport("# Review\n").problems.single()).contains("section 3")
        assertThat(ReportFindings.ofReport(text.replace("- Status: done", "- Status: open")).problems.last())
            .contains("two findings")
        assertThat(ReportFindings.ofReport(text.replace("`a.kt:2`", "the parser")).problems[1])
            .contains("F2", "the parser")
    }

    @Test
    fun `ADR 016 names as many converted reports as the folder of the variants holds`() {
        val folder = Path.of(checkNotNull(javaClass.getResource("/variants/review")).toURI())
        val count = Files.list(folder).use { files -> files.filter { it.toString().endsWith(".md.txt") }.count() }
        val adr =
            Path
                .of(
                    System.getProperty("user.dir")
                ).parent
                .resolve("docs/adr/016-adversarial-review-before-a-push.md")

        assertThat(adr.readText().replace(Regex("""\s+"""), " ")).contains("${NUMBERS[count.toInt()]} review reports")
    }

    private companion object {
        val NUMBERS = listOf("no", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine")
    }
}
