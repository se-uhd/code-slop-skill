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

The measurements in `docs/measurements.md` found justified findings of deterministic rules, such as a call order that
a decision record requires. They also found hundreds of findings of `repeats-production-text`, whose cases need
judgment. A repository that adopts the scanner cannot fix them all at once, and it would turn off a scanner that allows
no exceptions.

## Considered Options

* Suppress findings with the annotations or comments of each language.
* One comment `code-slop: allow <key> <reason>` in every language, a configuration per rule, and a baseline.

## Decision(s)

The second option, because one form works in every language and in the reports of the review skills.

* `code-slop: allow <key> <reason>` covers its line, or the next statement and its block. `allow-file` covers the file.
  The reason needs at least two words, and an unknown rule key is an error.
* An exemption comment that starts its line can continue on the next lines of the same comment, up to three lines in
  all, so that it fits the line limit of its file. The keys stand on the first line, and the reason is the rest of the
  text on all lines. The exemption comment ends at an empty comment line, at a line with another code-slop directive,
  or at the end of the comment. An exemption comment after code on the same line does not continue.
* `[tests.rules.<key>]` in `code-slop.toml` turns a rule off for globs, for a pattern that the repository chose, such
  as models that read the code by reflection.
* The baseline `code-slop-baseline.tsv` holds the tolerated count per rule and file, and a count may only fall. A scan
  fails when a file has more findings than its count, and a full scan also fails when it has fewer.
  `--update-baseline` refuses to raise a count, and CI runs `--check-baseline-against` with the base of a pull request.
* The tests of this repository pass `scan-tests` in `gradle check`.

## Consequences

* An exemption comment exempts only the rules that it names, comment rules included, and never a whole comment. A
  repository that allows only some comment forms, such as `// ADR-NNN <text>`, names them in `[exemptions] after`, and
  the exemption comment then goes inside such a comment. Where a pointer has one line, a pointer with an exemption
  comment on its first line has up to three lines, as `// External: <link> <reason>` does.
* The review skills check whether the reason for each exemption and each baseline entry holds (rule
  `change-weakens-test`).
* The hooks also check the baseline during a turn: against HEAD after an edit, against HEAD^ after a commit, and at the
  end of the turn against its start ([ADR 012](012-baseline-guard-in-the-hooks.md)).
