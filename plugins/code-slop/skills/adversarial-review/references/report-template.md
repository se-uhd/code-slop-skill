# Report template

Write the report in Markdown with these sections, in this order. Put commands, paths, and output in code spans or code
blocks.

## 1. Scope

The repository, the commit, and the state of the working tree, and for a diff the base, the target, and the count of
changed files and lines. The version of code-slop, the client, whether the reviewers ran as subagents or one after
another in one session, the number of subagents, the start time and the run time, the documents of requirements and
design, and the hard constraints that the review followed.

## 2. Summary

| Area | Critical | Major | Minor | Refuted |
| --- | --- | --- | --- | --- |
| the ID and the title of the group | the counts of the confirmed findings | | | the count of the refuted ones |

## 3. Findings

The confirmed findings, the most severe first and then by area. Each one has the form of the brief of a reviewer, a
number of the report (`F1`, `F2`, and so on) in place of the number of the reviewer, the areas that found it, and the
verdict of the disproving pass with its reproduction.

## 4. Deterministic checks

Each command of `checks.txt` with its exit code and the count of violations per rule, and the violations, or the first
20 of them and the count of the rest.

## 5. Refuted findings

One line for each finding that did not survive the disproving pass, with the reason of the disprover.

## 6. Questions

The questions of the reviewers, each with its place.

## 7. Coverage

What held up, in one line per attempt, and the parts that the reviewers did not read. For a diff, a last section
"Outside the diff" lists the findings outside the changed lines and the code that depends on them, one line each, for
`/code-slop:adversarial-review`.
