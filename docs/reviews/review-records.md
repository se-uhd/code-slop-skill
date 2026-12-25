# Review records

`review-diff` and `review-rework` end with `code-slop write-review-record`, which records the review of a change for
the push check ([ADR 009](../adr/009-adversarial-review-before-a-push.md)).
[ADR 027](../adr/027-a-record-of-the-pushed-tip.md) states what a record holds and which record lets a push pass. The
code is in `cli/.../review/`. [push-check.md](push-check.md) describes how `check-push` reads the records, and
[review-skills.md](review-skills.md) the subagents of a review.

## Record

`code-slop write-review-record --root <repository> --report <path> --base <commit> --head <commit or worktree> --type
full|short|follow-up [--previous <record>]` writes a record and prints its ID in the row `[record-id] <ID>`, where the
ID is `<base tree>-<head tree>`, with a number appended for a second record of the same trees. The rows of the other
commands name a record by the first 12 characters of both trees and the number, such as `1047cdd31a35-6a6863545c03-2`,
and `--previous` takes a record by this form or by its ID. `--base empty` starts at the empty tree, for the review of a
whole repository before its first push. `--previous` names the record before the review, which a follow-up needs, a
full review may have, and a short review cannot have. The other rows of the two commands have these kinds:

| Command | Kinds of the rows |
|---|---|
| `write-review-record` | `review-records-not-required`, and for a refusal `unknown-review-type`, `follow-up-without-previous-record`, `short-review-with-previous-record`, `unreadable-report`, `unknown-commit`, `unusable-previous-record`, `report-without-issues`, `incomplete-issue`, `unknown-severity`, `unknown-status`, `duplicate-issue-id`, `unrecognized-issue-heading`, `field-outside-issue`, `duplicate-issue-field`, `unclosed-fence`, `short-review-over-line-limit`, `follow-up-over-line-limit`, `previous-record-of-another-tree`, and `issue-without-status` |
| `show-review-plan` | `unknown-commit` and `unusable-previous-record`; the lines of the plan keep their labels, such as `type:` |

### Plan of a review

`show-review-plan --base <commit> --head <commit or worktree> [--previous <record>]` prints the plan of a review before
its subagents start. The line `target:` gives the target of the review: the head commit, or for the working tree the
tree of its tracked, staged, and untracked files without the secret files. The line `lines:` gives the changed lines
without the exempt changes and with the untracked files, the line `type:` the review type that these lines call for, and
the line `categories:` the rule categories of the reviewers that the changed files need. With `--previous`, the plan
counts the changed lines as `write-review-record` counts them for a follow-up, and the review type below the limit is
`follow-up`. The plan reads `[review]` from the configuration of HEAD, as `write-review-record` does.

### Record store and lock

A record and the copy of its report are in `<git-common-dir>/code-slop/reviews/<id>/` (`RecordStore`), outside the
worktree, so that `gradle clean`, `git clean`, and the next review keep them. The local ref
`refs/code-slop/reviews/<id>` keeps the head from `git gc`. A record of the working tree takes as its head the tree of
the tracked and staged files, through a copy of the index. For the ref, it creates a commit of that tree with HEAD as
its parent, and it records the untracked files with the object IDs of their content, without the secret files that
rule 3 of `review-repo` names, such as `.env` or `*.pem`. The record holds the base and the head of the reviewed change,
each as a commit and its tree, and each finding of section 3 of the report. With `--previous`, the base is that of the
previous record.

`write-review-record` writes a record only where the push guard applies (`ReviewRequirement.applies`): where the
configuration of HEAD, of the upstream commit, or of the default branch of a remote requires review records
([push-guard.md](push-guard.md#repositories-where-the-guard-applies)). Elsewhere it writes nothing and prints the note
`review-records-not-required`. On a branch that is older than `[review] required = true` of the default branch, it
therefore writes the record that `check-push` needs.

`write-review-record` holds the lock `<git-common-dir>/code-slop/reviews.lock` while it reads and writes the records,
so two runs at once do not take one ID. It writes a new record into a temporary folder beside `reviews/` and moves the
folder into place in one step, which fails when a record of that ID exists. A command that reads the records therefore
never reads a part of a record, and a write that stops halfway leaves no folder without `record.json` in `reviews/`,
which the push check would name as an invalid record. Under the lock, each write first removes the temporary folders
that an interrupted write left.

### `record.json`

`record.json` is JSON with one member per line, so that people and the skills can read it: `id`, `kind`, `previous`
(the record before a follow-up or a full review with `--previous`), `time`, `base` and `head` (each with `commit` and
`tree`), `worktree` (whether the head is the working tree), `untracked` (the untracked files of such a review),
`issues`, `report` (the SHA-256 of `report.md`), and `hash`, which covers these members. Each finding has `id`, `title`,
`severity`, `places` (each as `path`, `path:start`, or `path:start-end`), and `state`, which holds its status. The
reason for a risk acceptance stays in the report. The ref of the record points to the head commit, or to the commit of
the reviewed working tree, which the next review with `--previous` uses as its base.

A record whose file or report changed after `write-review-record` wrote it counts as missing: `check-push` ignores it
with a note, and `--previous` cannot name it. A record of an earlier release holds other members, so its hash does not
match either ([ADR 025](../adr/025-no-code-for-an-earlier-release.md)).

### Findings of a report

`ReportIssues` reads the findings of a report: each heading `### I<n>. <title>` in section 3, with the lines `Severity:`
(critical, major, or minor), `Files:` with the file and its lines, and `Status:` (open, closed, closed in part, or
accepted). `ReportIssues` takes the headings, the lists, the quotes, and the code blocks of the report from the
CommonMark parser commonmark-java ([ADR 030](../adr/030-a-commonmark-parser-for-review-reports.md)), with the source
lines of each block. Section 3 starts at the first heading `## 3.` and ends only at the next heading `## 4.`, such as
`## 4. Deterministic checks`. The body of a finding ends at the next heading of section 3. `ReportIssues` does not read
the other lines of a finding, such as `Categories:`, and the other sections of the report hold no findings.

A field line may stand in a paragraph, in a list item at any depth, or in a quote, and may continue on an indented line
without a field name. Its field name may be in any markup, such as `**Status** :`, `` `Status:` ``, or `<b>Status</b>:`,
and its value in `*` or `_`. A code span that starts on the line and also holds the value is prose. A comment, a tag, or
a code span from an earlier line hides no field line. A line `Files:` without a value takes its places from the list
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

## Findings and the rework

A new finding of a review starts as `open`, whatever its status in the report. A follow-up
(`--type follow-up --previous <record>`) and a full review with `--previous <record>` start at the head of the previous
record, and `write-review-record` refuses such a review from another tree (`previous-record-of-another-tree`). The new
record starts at the base of the previous record, so it covers the change from there to its own head (ADR 027). It
carries each finding of the previous record with the status from its report, and it adds the other findings of the
report as `open`. The report numbers its new findings after the highest ID of the previous record and gives a finding of
the record the status `open` when the review finds its defect again (step 7 of `review-diff`). `write-review-record`
refuses a report that leaves out a finding of the previous record (`issue-without-status`), so that each finding gets a
status. Several records can name the same record with `--previous`, and each of them carries its findings for itself.

A finding that the verifier states as `accepted` is accepted in the record of that review, as one that it states as
`closed` is closed, and the report keeps the reason. ADR 009 states when the verifier accepts a risk, and how a
maintainer pushes a change with a risk that the verifier does not confirm.

A short review and a follow-up must cover fewer than `[review] short-lines` changed lines from their base to their head
(`short-review-over-line-limit` and `follow-up-over-line-limit`), whatever reviews came before them. A review with
`--previous` counts from the tree that the previous record reviewed. After a review of the working tree, that tree holds
the untracked files of the record, so a file that the review read as untracked adds only its changed lines, also when a
commit adds it before the follow-up. No ref keeps the objects of these files, and once `git gc` prunes one of them, the
count starts at the head of the record. A larger rework needs a full review with `--previous`, which may change any
file at any size.
