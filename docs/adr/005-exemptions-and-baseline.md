# How does a repository accept a justified finding of the test scanner?

## Decision Metadata

### Status

Accepted, amended by [ADR-012](012-baseline-guard-in-the-hooks.md)

### Date

2026-11-27

### Involved

* Sebastian Baltes (decision)
* Claude Code (analysis and implementation)

## Context

The measurement of `docs/measurements.md` found justified findings of deterministic rules, such as a call order that a
decision record requires, and hundreds of findings of rule `repeats-production-text`, whose cases need judgment. A
repository that adopts the scanner cannot fix them all at once, and a scanner without an exception would be turned off.

## Considered Options

* Suppress findings with the annotations or comments of each language.
* One comment `code-slop: allow <key> <reason>` in every language, a configuration per rule, and a baseline.

## Decision(s)

The second option, because one form works in every language and in the reports of the review skills.

* `code-slop: allow <key> <reason>` covers its line, or the next statement and its block. `allow-file` covers the file.
  The reason needs at least two words, and an unknown rule key is an error.
* An exemption comment that starts its line continues on the next lines of its comment, up to three lines in all, so
  that a repository can wrap one that is longer than its line limit. The keys stand on the first line, and the reason
  is the text after them on all lines. The comment stops at an empty comment line, at a line with another directive of
  code-slop, and at the end of the comment, and an exemption comment after code on its line does not continue.
* `[tests.rules.<key>]` of `code-slop.toml` turns a rule off for globs, for a decision of the repository such as models
  that read the code by reflection.
* The baseline `code-slop-baseline.tsv` holds the tolerated count per rule and file and may only fall. A scan fails on
  more, a full scan fails on fewer, `--update-baseline` refuses to raise a count, and CI runs
  `--check-baseline-against` the base of a pull request.
* The tests of this repository pass `scan-tests` in `gradle check`.

## Consequences

* An exemption comment exempts only the rules that it names, also from the comment rules, and never a whole comment.
  A repository that allows only some forms of comment, such as `// ADR-NNN <text>`, names these forms in
  `[exemptions] after`, and the exemption comment then stands inside such a comment. Where a pointer has one line, a
  pointer whose first line holds an exemption comment has up to three lines, as `// External: <link> <reason>` does.
* The review skills check whether the reason of each exemption and of each baseline entry holds (rule
  `change-weakens-test`).
* The hooks check the baseline in a turn as well: against HEAD after an edit, against HEAD^ after a commit, and
  against the start of the turn at its end ([ADR 012](012-baseline-guard-in-the-hooks.md)).
