# How does `write-review-record` read the Markdown of a review report?

## Decision Metadata

### Status

Accepted

### Date

2026-12-23

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

`write-review-record` stores the status of each issue of a review report in the review record, and `check-push`
refuses a push while an issue of the record is open ([ADR 027](027-a-record-of-the-pushed-tip.md)). A record that
leaves out an open issue of the report lets the push pass. Up to 2026-12-23, `ReportIssues` read the report with
regular expressions on its lines: one for the code fences, one for the headings, one for the end of section 3, and one
for the field lines `Severity:`, `Files:`, and `Status:`. The follow-up review of the rework of 2026-12_rev7 on
2026-12-23 found reports that these expressions read otherwise than CommonMark, so that an open issue got no place in
the record:

* A closing fence counted at any indentation, while CommonMark allows at most 3 spaces. A Markdown file that indents a
  fence by 3 spaces in a list item has this fence with 4 spaces in `git diff`. The block of a quoted diff therefore
  ended early, and the lines up to the next code block, the next issue among them, counted as code. When the diff was
  the last code block, a valid report was refused as `unclosed-fence`.
* A line that starts with a code span of three backticks, a backtick fence whose info string holds a backtick, and a
  fence line in an indented code block opened a block that CommonMark does not open.
* `ReportIssues` kept the first line of each field of an issue body, so an open issue below a closed one, written as a
  bold paragraph or as a list item in place of a heading, joined the closed issue.
* Section 3 ended at any numbered heading `## <n>.`, so no issue after an unfenced quoted line
  `## 5. Outside the diff` counted.

None of the 188 reports on the machine of the maintainer lost an issue in this way, but eight Markdown files of this
repository indent a fence by 3 spaces, and a quoted diff of one of them is enough.
[ADR 001](001-one-jar-for-the-hooks-and-checks.md) requires an ADR that weighs a new dependency of the CLI jar against
code in the CLI.

## Considered Options

* Own CommonMark rules in the regular expressions of `ReportIssues`: the indentation of fences, the info strings, list
  items and their continuation lines, lazy continuation lines, quotes, setext headings, HTML blocks, and the end of a
  fenced block at the end of its list item.
* The library commonmark-java, `org.commonmark:commonmark`, according to its README
  (<https://github.com/commonmark/commonmark-java>) a "Java library for parsing and rendering Markdown text according
  to the CommonMark specification", whose core "has no dependencies".
* A release with the gap left open, with the limits of the parser in the documentation.

## Decision(s)

The maintainer chose commonmark-java on 2026-12-23 and rejected the other two options:

* Each rule of the CommonMark specification that own expressions leave out is a place where the record and the
  rendered report disagree, and the rules depend on each other, such as a lazy continuation line of a paragraph in a
  list item. One review found four such places in expressions that an earlier fix had already extended.
* A release with the gap lets `check-push` pass a push whose report holds an open issue, the case that the push check
  has to refuse.
* commonmark-java gives each block and each inline its source lines and columns
  (`IncludeSourceSpans.BLOCKS_AND_INLINES`), so that each refusal names its line of the report. Its license,
  BSD-2-Clause, allows the copy in the CLI jar with its notice.

`ReportIssues` reads the abstract syntax tree of commonmark-java 0.33.0:

* Section 3 holds the blocks of the document after the first heading `## 3.` up to the next heading `## 4.`, and a
  second heading `## 4.` is refused. Each other heading of section 3, at any level or depth, is refused, unless it is a
  heading `### I<n>. <title>` outside a list and a quote. The body of an issue ends at the next heading.
* A field line is a line of a paragraph at any depth of the body, in a list item or a quote included. A second line of
  a field in one body is refused as `duplicate-issue-field`, and a field line outside a body as `field-outside-issue`.
  A regular expression still decides the text of a field line, because CommonMark has no fields. The field name may
  be plain, or bold or italic with `*` or `_`, with the colon inside or outside the markup.
* A fenced or an indented code block holds no heading and no field line. A fenced block without a closing fence is
  refused as `unclosed-fence`, also where CommonMark ends it at the end of the document or of its list item.
* A CommonMark parser leaves the content of an HTML block unparsed, so a line in it that looks like a heading or a
  field line is refused. A comment that no line closes would otherwise hide every later issue. In a report without a
  section 3, the heading lines and the field lines of each HTML block are refused too, since a comment may hide the
  heading `## 3.`.

Shadow moves the packages of commonmark-java to `de.seuhd.codeslop.shaded.commonmark`, as it moved SnakeYAML while the
CLI used it, keeps its license as `META-INF/LICENSE-commonmark-java.txt`, and leaves out its `module-info.class`.

## Consequences

* The CLI jar grows by about 190 KB, the compressed classes of commonmark-java.
* According to the README, the API of a 0.x release "may break between minor releases", so an update of
  commonmark-java may need a change of `ReportIssues`. `ReportIssuesTest` reads each case of the review of 2026-12-23
  and fails when an update changes the result of a case. Each update also needs new entries in
  `gradle/verification-metadata.xml`.
* A report in the form of the template gives the same issues as before. A report with another heading in section 3, such
  as `### Major` above the issues of one severity, a second field line in an issue, or a section 3 without a heading
  `## 4.` after it and with later sections, is refused. `report-template.md` of `review-repo` holds the same rules.
* `ReportIssues` records an issue only from its heading `### I<n>.` and its field lines. A list item or a table row
  with the ID of an issue but without them, such as `- I2: the guard passes (open)`, gives no issue and no refusal,
  because no block of CommonMark sets such a line apart from prose. Under `report-template.md`, each issue must have
  its heading and its field lines, and none of the 58 stored reports holds a list or a table before its first issue.
* A field name in a code span or in inline HTML, such as `` `Severity:` major ``, starts no field line, so such an
  issue below a bold line in place of its heading gives no issue and no refusal. Two stored reports of 2026-12-23 start
  a line of prose with a code span such as `` `Status: 200 on each request.` ``.
* In a quoted diff, a fence on a context line with no info string and at most 2 spaces of indentation in its file closes
  a fence of the same character around the diff, unless that fence is longer, as a fence line in any other quote does.
  The record agrees with the rendered report. Under `report-template.md`, a fence around a quote must be longer
  than each fence in the quote.
* Only `ReportIssues` uses commonmark-java. `MarkdownLines`, which `check-markdown` uses, and `CommentRules.slugs` of
  `check-comments` keep their own reading of fences.
