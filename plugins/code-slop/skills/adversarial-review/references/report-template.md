# Report template

Write the report in Markdown with these sections, in this order. Put commands, paths, and output in code spans or code
blocks. `code-slop review-record` reads the findings of the review of a change from section 3, so headings of the form
`### F<n>.` must appear only in that section.

## 1. Scope

The status: `running`, `stopped`, or `complete`. The repository, the commit, and the state of the working tree, and for
a diff the base, the target, and the number of changed files and lines. The section must also contain:

- the version of code-slop and the client;
- for a diff, the kind of review (`full`, `short`, or `verify`) and the reason for it, and for `verify` the ID of the
  previous record;
- the areas that the reviewers checked, and for a diff the areas that the changed files did not need;
- whether the reviewers ran as subagents or one after another in one session;
- the number of reviewers and disprovers, and the limit on disprovers;
- the start time and the run time;
- the documents with the requirements and the design;
- the hard constraints that the reviewers followed, each with its file and how they followed it, such as the container
  in which the tools ran;
- a stopped run that this run cleaned up, with the path of its scratch directory.

After `code-slop review-record` runs, the Scope section of a diff review must also give the record ID and the cost of
the review from the record, such as the time and the tokens of each subagent.

## 2. Summary

| Area | Critical | Major | Minor | Refuted |
| --- | --- | --- | --- | --- |
| the key and the title of the group | the counts of the confirmed findings | | | the count of the refuted ones |

Count each finding once, under the area of its rule. The finding must list the other areas in which a reviewer found it.
Count a finding of the group `missing-tests` of `rules/tests.toml` under the area of the reviewer that found it.

For a verification pass, add a table of the findings of the previous record:

| Status | Findings |
| --- | --- |
| `closed`, `closed in part`, `open`, or `accepted` | the IDs of the findings with that status |

## 3. Findings

The confirmed findings, the most severe first, and then by area. The ID of a finding is `F<n>`, where `<n>` counts from
1 in the order of the report. A verification pass must list each finding of the previous record with its ID, and then
its new findings, numbered after the highest number of that record. Each finding must have the form that the brief of a
reviewer gives, with the ID in place of the reviewer's number. Its first lines must be `Severity:`, `Files:`, and
`Status:`, in this order, followed by the other lines of the brief. The line `Areas:` must hold the ID that each
reviewer gave the finding, such as `robustness-1`, and the verdict of the disproving pass. `code-slop review-record`
compares these IDs and the severity with the verdicts of the disprovers:

```markdown
### F<n>. The sync hangs without end when the server accepts the connection and never answers
- Severity: major
- Files: `src/sync/fetch.ts:41`
- Status: open
- Rule: limit-every-wait-and-resource
- Areas: robustness-1. Disproving pass: confirmed as major.
- Evidence: the commands and their output
- Requirement: README, "sync ends with exit code 1 when the server does not answer".
- Fix: Pass a timeout of 30 s to the request, and report it as exit code 1.
```

In a full or a short review, the status of each finding must be `open`. A verification pass must give each finding of
the previous record the status of its verdict: `closed`, `closed in part`, `open`, or `accepted`. It must add a line
`Verification:` with the reason and the rerun. A finding that the record already lists as `closed` or `accepted` must
keep that status, unless the verifier reports it as open again. A new finding of a verification pass must be `open`,
and its line `Areas:` must hold the ID that the verifier gave it, such as `new-1`.

Quote the commands and the output of each reproduction, because the scratch directory is gone when the user reads the
report.

## 4. Deterministic checks

Each command in `checks.txt` with its exit code and the number of violations per rule. List the violations, or the
first 20 and the number of the rest.

## 5. Refuted findings

One line for each finding that did not survive the disproving pass, with the reason that the disprover gave. A
verification pass has no disproving pass, so this section stays empty.

## 6. Questions

The questions of the reviewers, each with its place. This section must not contain findings.

## 7. Coverage

What held up, in one line per attempt, and the parts that the reviewers did not read.

## 8. Outside the diff

Only for a diff: the defects outside the changed lines and the code that depends on them, one line each, for the skill
`adversarial-review`. This section must not contain findings, because the review of the change did not check these
defects.
