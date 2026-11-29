# Report template

Write the report in Markdown with these sections, in this order. Put commands, paths, and output in code spans or code
blocks.

## 1. Scope

The status: `running`, `stopped`, or `complete`. The repository, the commit, and the state of the working tree, and for
a diff the base, the target, and the count of changed files and lines. The scope also names these facts:

- the version of code-slop and the client;
- whether the reviewers ran as subagents or one after another in one session;
- the number of reviewers and disprovers, and the limit of the disprovers;
- the start time and the run time;
- the documents of requirements and design;
- the hard constraints that the reviewers followed, each with its file and how they followed it, such as the container
  in which the tools ran;
- a stopped run that this run cleaned up, with the path of its scratch directory.

## 2. Summary

| Area | Critical | Major | Minor | Refuted |
| --- | --- | --- | --- | --- |
| the ID and the title of the group | the counts of the confirmed findings | | | the count of the refuted ones |

Count each finding once, under the area of its rule. The finding names the other areas that found it.

## 3. Findings

The confirmed findings, the most severe first and then by area. Each one has the form of the brief of a reviewer, with a
number of the report (`F1`, `F2`, and so on) in place of the number of the reviewer. Each one also names the areas of
the reviewers that found it and the verdict of the disproving pass. Quote the commands and the output of each
reproduction, because the scratch directory is gone when the user reads the report.

## 4. Deterministic checks

Each command of `checks.txt` with its exit code and the count of violations per rule, and the violations, or the first
20 of them and the count of the rest.

## 5. Refuted findings

One line for each finding that did not survive the disproving pass, with the reason of the disprover.

## 6. Questions

The questions of the reviewers, each with its place.

## 7. Coverage

What held up, in one line per attempt, and the parts that the reviewers did not read.

## 8. Outside the diff

Only for a diff: the defects outside the changed lines and the code that depends on them, one line each, for
`/code-slop:adversarial-review`.
