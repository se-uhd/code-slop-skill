# Report template

Contents:

- [1. Scope](#1-scope)
- [2. Summary](#2-summary)
- [3. Findings](#3-findings)
- [4. Deterministic checks](#4-deterministic-checks)
- [5. Refuted findings](#5-refuted-findings)
- [6. Questions](#6-questions)
- [7. Coverage](#7-coverage)
- [8. Outside the diff](#8-outside-the-diff)

Write the report in Markdown with these sections, in this order. Put commands, paths, and output in code spans or code
blocks, and close each code block. A fence around a quote must be longer than each fence in the quote.
`code-slop write-review-record` reads the findings of the review of a change from section 3, so headings of the form
`### I<n>.` must appear only in that section. Section 3 ends at the heading `## 4. Deterministic checks`. It must hold
no heading other than the finding headings `### I<n>. <title>`, no line `Severity:`, `Files:`, or `Status:` outside a
finding, and no second such line in one finding, because `write-review-record` refuses such a report. It also reads the
three items at the start of section 1.

## 1. Scope

The section starts with this list, with each of the three items once in the section:

```markdown
- Status: complete
- Target: <the target of the plan>
- Categories: functional-correctness, robustness, security, tests, maintainability, architecture, documentation,
  root-cause
```

The status is `running`, `stopped`, or `complete`. The target is the text after `target:` in the plan, which holds the
base and the target, or without a plan the commit ID that the review reads. Do not change it after the reviewers start.
The categories are the rule categories of each reviewer that returned its findings, and in a follow-up those of the
verifier, with `tests` for the test rule set. After the list come the repository, the commit, and the state of the
working tree, and for a diff the base and the number of changed files and lines. The section must also contain:

- the version of code-slop and the agentic coding tool;
- for a diff, the review type (`full`, `short`, or `follow-up`) and the reason for it, and for `follow-up` and for a
  full review with `--previous` the ID of the previous record;
- the reviewers with their rule categories, and for a diff the reviewers that the changed files did not need;
- whether the reviewers ran as subagents or one after another in one session;
- the number of reviewers and critics, and the number of findings of each critic;
- the start time and the run time;
- the documents with the requirements and the design;
- the hard constraints that the reviewers followed, each with its file and how they followed it, such as the container
  in which the tools ran;
- a stopped run that this run cleaned up, with the path of its scratch directory.

After `code-slop write-review-record` runs, the Scope section of a diff review must also give the record ID.

## 2. Summary

| Rule category | Critical | Major | Minor | Refuted |
| --- | --- | --- | --- | --- |
| the rule ID and the title of the rule category | the counts of the confirmed findings | | | the count of the refuted ones |

Count each finding once, under the rule category of its rule in `rules/review.toml`, a finding of `rules/tests.toml` in
the row `tests`, and a finding of a test convention of the repository in a row of its own. The finding must list the
other categories in which a reviewer found it.

For a follow-up and a full review with `--previous`, add a table of the findings of the previous record:

| Status | Findings |
| --- | --- |
| `closed`, `closed in part`, `open`, or `accepted` | the IDs of the findings with that status |

## 3. Findings

The confirmed findings, the most severe first, and then by rule category. The ID of a finding is `I<n>`, where `<n>`
counts from 1 in the order of the report. A follow-up and a full review with `--previous` must list each finding of the
previous record with its ID, and then their new findings, numbered after the highest number of that record. Each finding
must have the form that the brief of a reviewer gives, with the heading `### I<n>.` in place of the reviewer's heading,
such as `### robustness-1.`, and with the line `Status:` after the line `Files:`. Its first lines must be `Severity:`,
`Files:`, and `Status:`, in this order, followed by the other lines of the brief. The line `Categories:` must hold the
ID that each reviewer gave the finding, such as `robustness-1`, and the line `Verdict:` the verdict of the critic:

```markdown
### I<n>. The sync hangs without end when the server accepts the connection and never answers
- Severity: major
- Files: `src/sync/fetch.ts:41`
- Status: open
- Rule: uncontrolled-resource-consumption
- Categories: robustness-1
- Verdict: confirmed as major
- Evidence: the commands and their output
- Requirement: README, "sync ends with exit code 1 when the server does not answer".
- Fix: Pass a timeout of 30 s to the request, and report it as exit code 1.
```

In a full or a short review, the status of each new finding must be `open`. A follow-up and a full review with
`--previous` must give each finding of the previous record the status of the verdict of the verifier: `closed`,
`closed in part`, `open`, or `accepted`. They must add a line `Verification:` with the reason and the rerun. A finding
that the record already lists as `closed` or `accepted` must keep that status, unless the verifier reports it as open
again. A new finding of a follow-up must be `open`, and its line `Categories:` must hold the ID that the verifier gave
it, such as `security-1`.

Quote the commands and the output of each reproduction, because the scratch directory is gone when the user reads the
report.

## 4. Deterministic checks

Each command in `checks.txt` with its exit code and the number of findings per rule, and the command that lists the
findings again, with `--root` at the root of the repository.

## 5. Refuted findings

One line for each finding that the critics refuted, with the reason that the critic gave. A defect that a critic
refuted only because the base of the change has it too belongs in section 8 instead. A follow-up has no critics, so
this section stays empty.

## 6. Questions

The questions of the reviewers, each with its place. This section must not contain findings.

## 7. Coverage

What held up, in one line per attempt, and the parts that the reviewers did not read.

## 8. Outside the diff

Only for a diff: the defects outside the changed lines and the code that depends on them, and the defects that the base
of the change has in the same way, one line each, for the user and the skill `review-repo`. This section must not
contain findings, because the review of the change did not check these defects.
