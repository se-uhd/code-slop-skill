# How does a repository accept a justified finding?

## Decision Metadata

### Status

Accepted

### Date

2026-12-27

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

`scan-tests` fails on each error, and a repository sometimes has a reason to keep an error. On 2026-11-27,
`scan-tests` with its defaults over the main checkouts of the five repositories that used code-slop found no false
positive of a deterministic rule. It found justified findings, such as 13 reads of the code by reflection in two folders
of models that check the code by design, and between 189 and 481 findings of a heuristic rule in each of three
repositories. A repository that adopts code-slop cannot fix all findings at once, and it would turn off a check that
allows no exception.

## Considered Options

* Suppress a finding with the annotations or comments of each language, such as `@Suppress` in Kotlin.
* One suppression comment for every language, a switch per rule in the configuration file, and a baseline whose counts
  may only fall.

## Decision(s)

The second option, because one form works in every language, also in a shell script or a YAML file without
annotations, and the review skills read the same form when they judge a reason.

* A suppression comment `code-slop: allow <rule ID>[,<rule ID>...] <reason>` after code covers its line. On a line of
  its own, it covers the next statement with its blocks in `scan-tests`, or only the head of a class or of a group of
  tests. In `check-comments`, it covers the rest of its comment, and at the end of its comment also the comment or the
  declaration directly below it. `code-slop: allow-file <rule ID> <reason>` covers the whole file.
* A suppression comment can stand in a line comment, a block comment, or a doc comment of the language. Its rule IDs
  stand on its first line, separated by commas, and the reason is the rest of its text, which may continue on the next
  lines of the same comment, up to three lines in all. A suppression comment without a rule ID, with an unknown rule
  ID, or with a reason without a letter ([ADR 023](023-a-source-for-each-number.md)) covers nothing. `scan-tests`
  reports such a suppression comment in a test file, and one that covers no finding.
* A repository that allows only some comment forms, such as `// ADR-NNN <text>`, names their patterns in
  `[suppressions] after`. A suppression comment then follows such a pattern, as in
  `// ADR-NNN code-slop: allow <rule ID> <reason>`, and the messages of the checks show the form of the first pattern.
* `[rules.<rule ID>]` in the configuration file turns a rule off with `enabled = false`, leaves files out of it with
  the exclusions of `exclude`, and sets its options, such as `min-words`
  ([ADR 021](021-one-table-that-switches-the-rules.md)). A setting that removes findings needs a `reason` that holds a
  letter, and a scan of all test files prints the reason as a note.
* The baseline at `[tests] baseline`, by default `code-slop-baseline.csv`, holds the tolerated count of errors per rule
  and file. A scan fails when a file has more errors of a rule than its count, and a scan of all test files also fails
  when a file has fewer, so that each fix lowers a count. `update-baseline` writes a missing baseline, lowers the counts
  of an existing one, and refuses to raise a count. `check-baseline <rev>` and the hooks keep a change from raising a
  count ([ADR 008](008-baseline-counts-that-only-fall.md)).
* The baseline is CSV as RFC 4180 defines it, with the header `rule,file,count`. It uses CSV and not TSV, because RFC
  4180 defines a quoted field, so that a path can hold a comma, a quote, or a tab, while the registration of TSV allows
  no tab in a field. Each record ends with an LF, as in the other text files that code-slop writes, so that Git and a
  diff show no CR. The reader also reads CRLF and skips empty lines.
* `fixed-wait` and the check for a test that only logs read a Go test file with a custom build tag, such as
  `//go:build e2e`, as any other test file. A repository names its exceptions in `[tests.go] exempt-build-tags`, with a
  `reason`. A file is exempt when plain `go test` never builds it and a run with some of the named tags does, so
  `probe` exempts `//go:build probe || smoke`. The rejected option exempts every file that plain `go test` never
  builds. On 2026-12-27, it hid 78 findings in 34 files of one repository, and 68 of them were in end-to-end and
  integration tests.
* `overcoupled-test` fails for a call count in `node:test` as in the other frameworks, when an assertion compares the
  count with another value than 0 or 1. The rejected option only warns there. A failure keeps the pressure of the rule,
  and a suppression comment gives the reason for each justified count.
* `production-logic-in-test` only warns on a limit constant in a Go test. The maintainer decides after judging the
  findings whether it fails. On 2026-12-27, it found 264 lines in 64 files of one repository. In a random sample of 30,
  25 tests passed with a wrong value of the constant, by a run with a changed constant or, for 6 of them, by reading.
* The tests of this repository must pass `scan-tests`, which `gradle check` runs.

## Consequences

* A suppression comment covers only the rules that it names, comment rules included, and never a whole comment. Where
  a reference has one line, a reference with a suppression comment on its first line has up to three lines, as
  `// External: <url> <reason>` does.
* A suppression comment covers a finding of `scan-tests` or `check-comments`. It covers no finding of the comparison
  with an earlier state ([ADR 034](034-losses-over-all-changed-tests.md)), because a change must not exempt itself from
  that comparison. Neither does it cover a finding of a Markdown file, of the configuration, or of a suppression
  comment, or a failure to read or to compare a file.
* A change that removes `[suppressions] after`, adds a pattern to it, or adds a tag to `[tests.go] exempt-build-tags` is
  a `loosened-configuration` finding. A first pattern that does not match an empty prefix passes, because the plain
  suppression comment then stops counting.
* The review skills judge whether the reason of each suppression comment and of each baseline entry holds, under the
  variation "A change that weakens a check" of `workaround`.
* A program that reads CSV, such as a spreadsheet, opens the baseline without settings.
