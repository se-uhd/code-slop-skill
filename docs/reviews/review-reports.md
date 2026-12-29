# Review reports

`code-slop write-review-record` reads the report of a review of a change and writes its findings into a review record
([review-records.md](review-records.md)). It refuses a report that does not match the plan of the review or whose
findings it cannot read. `report-template.md` of the skill `review-repo` holds the form of a report. The code is in
`cli/.../review/`.

## Scope of a report

`ReportScope` reads three items from the lists of section 1 of a report, such as this list:

```markdown
- Status: complete
- Target: 5c95ca9fb7a4d1c2f0b36e88a90d47ce1f2ab305..9c75b0954a041c6fba7a29c3891912cf1fe1532d
- Categories: maintainability, architecture, documentation, root-cause
```

`write-review-record` computes the plan of the review again, for the same base, head, and previous record as
`show-review-plan` ([Plan of a review](review-records.md#plan-of-a-review)), and compares the items with it:

- `Status:` must be `complete` (`incomplete-report`).
- `Target:` must be the base and the target in the line `target:` of the plan (`report-of-another-target`), so the
  report of a review of the last commit gives no record of a whole push. An edit of the working tree after the plan
  changes the target, and a commit of the reviewed files does not. The report of a review of the
  working tree must therefore be at a path that Git ignores or outside the repository.
- `Categories:` must hold each rule category in the line `categories:` of the plan (`missing-rule-category`). A
  category that no changed file needs may stand there too.

Each refusal names the line of its item. An item that is missing or stands twice gets the same refusal as a wrong one.
An item may continue on the next line, and it may hold emphasis and code spans. These refusals catch mistakes, such as a
review that ended early, not a report with a false statement
([ADR 027](../adr/027-a-record-of-the-pushed-tip.md)).

## Findings of a report

`ReportIssues` reads the findings of a report: each heading `### I<n>. <title>` in section 3, with the lines `Severity:`
(critical, major, or minor), `Files:` with the file and its lines, and `Status:` (open, closed, closed in part, or
accepted). `ReportIssues` takes the headings, the lists, the quotes, and the code blocks of the report from the
CommonMark parser commonmark-java ([ADR 030](../adr/030-a-commonmark-parser-for-review-reports.md)), with the source
lines of each block. Section 3 starts at the first heading `## 3.` and ends only at the next heading `## 4.`, such as
`## 4. Deterministic checks`. The body of a finding ends at the next heading of section 3. `ReportIssues` does not read
the other lines of a finding, such as `Categories:`, and the other sections of the report hold no findings.

A field line may stand in a paragraph, in a list item at any depth, or in a quote, and may continue on an indented line
without a field name. Its field name may be in any markup, such as `**Status** :`, `` `Status:` ``, or `<b>Status</b>:`,
and its value in `*` or `_`. An image or a code span with the value starts no field line. A comment, a tag, or a code
span from an earlier line hides no field line. A line `Files:` without a value takes its places from the list
items below it. A code block holds no heading and no field line, so a quoted line `## Summary` does not change a
finding. A fenced block ends only where CommonMark ends it: at a closing fence with at most 3 spaces of indentation, or
at the end of its list item or quote. A context line of a quoted diff starts with one space, so a fence on it with no
info string and fewer than 3 spaces of indentation in its file closes a fence of the same character around the diff,
unless that fence is longer. In the line `Files:`, a word in a code span is a path, such as `Makefile:12`, and a word
outside a code span is a path only when it has a line number, a dot, or a slash.

`ReportIssues` refuses a report without a section 3 (`report-without-issues`), and a finding that lacks a field line or
names no file (`incomplete-issue`), that has an unknown value, or whose ID appears twice. It also refuses each line that
it cannot read as a part of exactly one finding or as text outside the findings, because a record that leaves out an
open finding of the report would let `check-push` pass the push (ADR 027). Each refusal names its line of the report.
These lines are:

- each heading of section 3 that is not a heading `### I<n>. <title>` outside a list and a quote, such as
  `## 5. Outside the diff`, `### F1.`, `### I1:`, `#### I1.`, `### Major`, or `> ### I2.`, each heading line in an
  HTML block of section 3, and a second heading `## 4.` (`unrecognized-issue-heading`);
- a line `Severity:`, `Files:`, or `Status:` of section 3 outside the body of a finding, such as below a heading that
  is not a finding heading, or one of these names before a colon anywhere in a line of an HTML block, such as a
  comment (`field-outside-issue`);
- a second line `Severity:`, `Files:`, or `Status:` in the body of one finding, nested or not, such as the lines of a
  finding below a bold line `**I2. Title**` in place of its heading (`duplicate-issue-field`);
- a code fence that no line closes, even where CommonMark ends the block at the end of the document or of its list
  item, because the lines after it would hold no finding (`unclosed-fence`). A report whose open fence hides the heading
  `## 3.` gets this refusal beside `report-without-issues`, and a report whose HTML comment hides it gets a refusal
  of each heading line and field line in the comment.

A list item or a table row with the ID of a finding but without its heading and field lines, such as
`- I2: the guard passes (open)`, gives no finding and no refusal.

A record reads its places back as it stores them, not with this parser, so that its hash still matches.
`cli/src/test/resources/variants/review/` holds one report of each review type, and its folder `cases/` the reports of
the reviews of 2026-12-23.
