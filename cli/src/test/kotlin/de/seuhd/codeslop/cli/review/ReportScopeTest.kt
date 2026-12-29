package de.seuhd.codeslop.cli.review

import de.seuhd.codeslop.cli.Cli
import de.seuhd.codeslop.cli.Terminal
import de.seuhd.codeslop.cli.check.CheckResult
import de.seuhd.codeslop.cli.support.OutputRows
import de.seuhd.codeslop.cli.support.words
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

/**
 * The refusals of `write-review-record` for a report whose section 1 does not match the plan that `show-review-plan`
 * printed: its status, its target, and the rule categories of its reviewers (ADR 027).
 */
class ReportScopeTest {
    @TempDir
    lateinit var work: Path

    private val reviews by lazy { Reviews(work) }
    private val template =
        Path
            .of(System.getProperty("user.dir"))
            .parent
            .resolve("plugins/code-slop/skills/review-repo/references/report-template.md")

    private class Ended(
        val code: Int,
        val output: String,
        val rows: List<Pair<String?, String>>,
        val error: String
    )

    private fun run(vararg args: String): Ended {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val terminal = Terminal(PrintStream(out), PrintStream(err), reviews.root, InputStream.nullInputStream())
        val code = Cli(terminal).run(args.toList())
        return Ended(code, "$out".trim(), OutputRows.placesAndKinds("$err"), "$err")
    }

    private fun plan(
        base: String,
        head: String,
        vararg previous: String
    ): Map<String, String> =
        run("show-review-plan", "--base", base, "--head", head, *previous)
            .output
            .lines()
            .associate { it.substringBefore(": ") to it.substringAfter(": ") }

    private fun record(
        text: String,
        base: String,
        head: String,
        vararg type: String = arrayOf("--type", "full")
    ): Ended {
        val report = Files.writeString(work.resolve(REPORT), text)
        return run("write-review-record", "--report", "$report", "--base", base, "--head", head, *type)
    }

    private fun recordId(ended: Ended): String {
        assertThat(ended.rows).isEmpty()
        assertThat(ended.code).isEqualTo(CheckResult.EXIT_CLEAN)
        return ended.output.removePrefix("[record-id] ")
    }

    private fun assertRefused(
        ended: Ended,
        vararg rows: Pair<Int?, String>
    ) {
        val report = work.resolve(REPORT)
        assertThat(ended.rows)
            .containsExactlyElementsOf(rows.map { [line, kind] -> (line?.let { "$report:$it" } ?: "$report") to kind })
        assertThat(ended.code).isEqualTo(CheckResult.EXIT_ISSUES)
        assertThat(ended.output).isEmpty()
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "- Status: running | 5",
            "- Status: stopped | 5",
            "- Status: complete, without critics | 5",
            "- Status: complete;- Status: running | 6",
            "- The status is complete. | ",
            "~~~;- Status: complete;~~~ | "
        ]
    )
    fun `refuses the report of a review that is not complete, at the line of its status`(
        status: String,
        line: Int?
    ) {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")

        val refused =
            record(
                text("${status.replace(';', '\n')}\n\n- Target: ${range(base, head)}\n- Categories: $ALL"),
                base,
                head
            )

        assertRefused(refused, line to "incomplete-report")
        assertThat(RecordStore(Trees(reviews.root)).all().first).isEmpty()
    }

    @Test
    fun `reads the three lines in markup, on continued lines, and in an ordered list`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val wrapped = ALL.replace("robustness, ", "robustness,\n  ")

        val marked = "* **Status:** `complete`\n* **Target**: `${range(base, head)}`\n* __Categories:__ $wrapped"
        val numbered = "1. Status: Complete.\n2. Target: ${range(base, head)}\n3. Categories: `${ALL.replace(
            ", ",
            "`, `"
        )}`"

        assertThat(listOf(marked, numbered).map { recordId(record(text(it), base, head)) })
            .containsExactly(
                "${reviews.tree(base)}-${reviews.tree(head)}",
                "${reviews.tree(base)}-${reviews.tree(head)}-2"
            )
    }

    @Test
    fun `records a report whose scope starts with the list of the report template`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val list = Files.readString(template).substringAfter("## 1. Scope").substringAfter("```markdown\n")

        val passed = record(text(list.substringBefore("\n```").replace(Regex("<.*>"), range(base, head))), base, head)

        assertThat(recordId(passed)).isEqualTo("${reviews.tree(base)}-${reviews.tree(head)}")
    }

    @Test
    fun `reports each refusal of one report, and reads the lines only in section 1`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val scope = scope(range(base, head))
        val finding = "### I1. A defect\n\n- Severity: minor\n- Files: `src/app.sh:1`\n- Categories: robustness-1"
        val later = "# Review\n\n## 1. Scope\n\nText.\n\n## 2. Summary\n\n$scope\n\n## 3. Findings\n\n$finding\n"

        val refused = record(later, base, head)
        val headless = record("# Review\n\n$scope\n\n## 3. Findings\n", base, head)

        assertRefused(refused, *NOTHING_READ, 15 to "incomplete-issue")
        assertRefused(headless, *NOTHING_READ)
    }

    @ParameterizedTest
    @ValueSource(strings = ["full", "short"])
    fun `refuses a review without a reviewer that a changed file needs, and names the rule categories`(type: String) {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val lacking = ALL.replace("security, ", "").removeSuffix(", tests")

        val refused = record(text(scope(range(base, head), lacking)), base, head, "--type", type)
        val silent = record(text("- Status: complete\n- Target: ${range(base, head)}"), base, head, "--type", type)

        assertRefused(refused, 7 to "missing-rule-category")
        assertThat(refused.error.words()).contains("security", "tests").doesNotContain("robustness", "documentation")
        assertRefused(silent, null to "missing-rule-category")
        assertThat(silent.error.words()).contains("security", "robustness", "documentation", "tests")
    }

    @Test
    fun `needs only the rule categories of the changed files, in a follow-up those of the rework`() {
        val base = reviews.head()
        val code = reviews.commit("src/app.sh", "echo two\n")
        val full = recordId(record(text(scope(range(base, code))), base, code))
        val guide = reviews.commit("docs/guide.md", "# Guide\n")
        val followUp = arrayOf("--type", "follow-up", "--previous", full)

        val planned = plan(code, guide, "--previous", full).getValue("categories")
        val lacking =
            record(text(scope(range(code, guide), "maintainability, architecture, root-cause")), code, guide, *followUp)
        val passed = record(text(scope(range(code, guide), planned)), code, guide, *followUp)

        assertThat(planned).isEqualTo("maintainability, architecture, documentation, root-cause")
        assertRefused(lacking, 7 to "missing-rule-category")
        assertThat(recordId(passed)).isEqualTo("${reviews.tree(base)}-${reviews.tree(guide)}")
    }

    @ParameterizedTest
    @ValueSource(strings = ["src/app.sh", "src/new.sh"])
    fun `refuses a review whose working tree changed after its plan, until a new plan gives the target`(path: String) {
        val base = reviews.head()
        reviews.repository.write("src/app.sh", "echo two\n")
        val before = plan(base, "worktree").getValue("target")
        reviews.repository.write(path, "echo fixed\n")

        val refused = record(text(scope(before)), base, "worktree")
        val after = plan(base, "worktree").getValue("target")
        val passed = record(text(scope(after)), base, "worktree")

        assertRefused(refused, 6 to "report-of-another-target")
        assertThat(after).isNotEqualTo(before)
        assertThat(recordId(passed)).startsWith(reviews.tree(base))
    }

    @Test
    fun `records a review of the working tree whose files a commit adds after the plan`() {
        val base = reviews.head()
        reviews.repository.write("src/new.sh", "echo new\n")
        val target = plan(base, "worktree").getValue("target")
        val head = reviews.commit("src/app.sh", "echo one\n")

        val passed = record(text(scope(target)), base, "worktree")

        assertThat(target).isEqualTo(range(base, reviews.tree(head)))
        assertThat(recordId(passed)).isEqualTo("${reviews.tree(base)}-${reviews.tree(head)}")
    }

    @Test
    fun `refuses a review of a commit whose report names another commit, a part of the ID, or no target`() {
        val base = reviews.head()
        val head = reviews.commit("src/app.sh", "echo two\n")
        val fix = reviews.commit("src/app.sh", "echo three\n")

        val other = record(text(scope(range(base, head))), base, fix)
        val part = record(text(scope(range(base, fix.take(12)))), base, fix)
        val alone = record(text(scope(fix)), base, fix)
        val twice = record(text("${scope(range(base, fix))}\n- Target: ${range(base, head)}"), base, fix)
        val none = record(text("- Status: complete\n- Categories: $ALL"), base, fix)
        val planned = record(text(scope(plan(base, fix).getValue("target"))), base, fix)

        listOf(other, part, alone).forEach { assertRefused(it, 6 to "report-of-another-target") }
        assertRefused(twice, 8 to "report-of-another-target")
        assertRefused(none, null to "report-of-another-target")
        assertThat(recordId(planned)).isEqualTo("${reviews.tree(base)}-${reviews.tree(fix)}")
    }

    @Test
    fun `refuses the report of a review of the last commit for a review that starts at an earlier one`() {
        val base = reviews.head()
        val first = reviews.commit("src/app.sh", "echo two\n")
        val head = reviews.commit("src/app.sh", "echo three\n")
        val report = text(scope(plan(first, head).getValue("target")))

        val push = record(report, base, head)
        val planned = record(report, first, head)

        assertRefused(push, 6 to "report-of-another-target")
        assertThat(recordId(planned)).isEqualTo("${reviews.tree(first)}-${reviews.tree(head)}")
    }

    // ADR-027 the base and the target of a plan
    private fun range(
        base: String,
        target: String
    ): String = "${reviews.tree(base)}..$target"

    private companion object {
        const val REPORT = "review.md"
        const val ALL =
            "functional-correctness, security, robustness, maintainability, architecture, documentation, " +
                "root-cause, tests"
        val NOTHING_READ =
            listOf("incomplete-report", "report-of-another-target", "missing-rule-category")
                .map { null to it }
                .toTypedArray()

        fun scope(
            target: String,
            categories: String = ALL
        ): String = "- Status: complete\n- Target: $target\n- Categories: $categories"

        fun text(scope: String): String =
            "# Review\n\n## 1. Scope\n\n$scope\n\n## 3. Findings\n\n## 4. Deterministic checks\n"
    }
}
