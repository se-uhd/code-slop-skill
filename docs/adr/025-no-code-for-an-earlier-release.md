# What does a release keep of the names and formats of an earlier release?

## Decision Metadata

### Status

Accepted

### Date

2026-12-22

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

A release of code-slop can rename a command, a configuration key, a rule ID, or a file, and it can change a format that
it reads, such as the baseline or a review record. Each consumer pins one release and moves to the next release in one
commit, its upgrade commit. Code that reads the names and formats of an earlier release, or that names the successor of
an old name, stays in every later release with its tests. The maintainer asked to "Remove code that is only there for
backwards-compatibility". code-slop sets the standards that its consumers follow, so a consumer can change its files in
the upgrade commit instead.

## Considered Options

* Keep the readers and the messages of an earlier release for one release, and remove them in the next.
* Keep no reader and no message of an earlier release, so that the upgrade commit of a consumer renames and converts
  everything in one step.

## Decision(s)

The second option. A release has no alias for an old name, no message that names the successor of an old name or key,
and no reader of an old format. The first option keeps each reader and its tests for one more release, and a consumer
that skips that release gets no message either.

* The configuration file of the worktree takes only the keys that a command or a skill reads, which `ConfigKeys` lists.
  `TableKeys` checks the keys of each table, so a key of an earlier release fails as a misspelled key does. The message
  names the table and the keys that the table takes, and every command that reads the file exits with code 2.
* `[rules]` takes any key, because `RuleSwitches` checks that the key is a rule ID of the rule sets. The table of a rule
  takes its options.
* `Config.committed` reads the configuration of a commit as it is, because a base can come from an earlier release.
  `check-files`, `check-changed-files`, and `scan-commit-tests` read the configuration of HEAD or of a commit this way,
  and they name each key of `[tests]`, `[rules]`, and `[suppressions]` that no reader takes. `check-push` names each
  such key of `[review]`.

## Consequences

* The upgrade commit of a consumer renames the keys and the rule IDs in the configuration file, the suppression
  comments, and the baseline, and it converts each file of an old format. The commands that read the configuration name
  each key that is left.
* Each change that an upgrade commit must apply needs an entry marked "Breaking:" in the changelog.
* The comparisons with a base read the base in its old form, so they report the upgrade commit, such as a renamed
  baseline entry as `raised-baseline-count` and a renamed switch of a rule as `loosened-configuration`. The maintainer
  commits the upgrade from a terminal and pushes it after its review.
* A review record of an earlier release holds other fields, so its hash no longer matches. `check-push` ignores such a
  record with a note, and a review with `--previous` cannot start from it
  ([ADR 027](027-a-record-of-the-pushed-tip.md)).
