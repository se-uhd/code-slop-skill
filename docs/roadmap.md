# Open work after 2026-12_rev7

This list holds the work that the maintainer chose for the releases after 2026-12_rev7.

## Releases before 2026-12_rev7

The code-slop releases and tags from 2026-11 to 2026-12_rev5 are to be deleted on GitHub. [release.md](release.md)
states that a release is never deleted, so the deletion first needs an ADR that changes this rule. `mise install`
downloads the jar that a `mise.toml` pins from its GitHub release, so the maintainer deletes a release only when
neither a consumer nor the `mise.toml` of `main` pins it. Each commit of this repository that pins one of these
releases, such as the commit of the tag 2026-12_rev7, whose `mise.toml` pins 2026-12_rev5, then fails in
`mise install` with `404 Not Found`. The release `tla2tools-1.8.0-8650790` holds the copy of TLC that `mise.toml`
pins, so it stays. Before the deletion, the maintainer checks the list of the releases and tags.
GitHub lets the owner delete an immutable release, but after the deletion, no new release can use its tag name.

## Copy of TLC

`mise.toml` pins TLC from the release `tla2tools-1.8.0-8650790` of this repository, a copy of the jar of TLA+ commit
8650790, because the TLA+ project replaces the jar of its release v1.8.0 at each commit to master. A later version of
TLC needs a copy in a new release of this repository. In the issue that
`.github/workflows/report-outdated-version-pins.yml` opens, the step for TLC is to bump the pin by hand with its
checksum and to run `mise install`. With a new version, the URL in `mise.toml` names a release `tla2tools-<version>`
that this repository does not hold, so `mise install` fails with `404 Not Found`, and no document describes how to
make the copy.

## Checks in CI

- Qodana fails on `main` with 105 problems, since `qodana.yaml` sets `failThreshold: 0` and the repository has no
  baseline.
- Neither the steps of [release.md](release.md) nor `.github/workflows/publish-release.yml` wait for Qodana, so
  2026-12_rev7 was published after the runs of `run-qodana.yml` on 7072270a and 56ffe055 had failed.
- Of these problems, 22 have a high severity, such as 10 duplicate arguments in `setOf` and `mapOf` and 8 unused
  symbols, and 83 a moderate one, such as string templates and collection builders.
- The tests of `RefusalsTest` that check linear time allow 5 seconds of CPU time for 200,000 repetitions. The case
  of `git config --get core.hooksPath` takes 1.3 seconds on the Mac of the maintainer, and it failed in two of the
  three attempts of the release workflow of 2026-12_rev7.

## Consumers

No consumer moves to 2026-12_rev7 before the work below is done. Each upgrade follows
[the upgrade from 2026-12_rev5](consumers/upgrade-from-2026-12_rev5.md) and adds the ai-slop plugin with its lint
hooks, since ai-slop checks the glossary, the writing rules, and the commit messages. A consumer whose remote pins
2026-12_rev4 or 2026-12_rev5 needs the push path of step 7 of
[Update a consumer](release.md#update-a-consumer) for its upgrade commit. A consumer on 2026-12_rev4 also needs the
changes of the section 2026-12_rev5 of the `CHANGELOG.md` of commit c423c19b.

## Shared glossary

`GLOSSARY.md` of ai-slop-skill is the shared glossary, according to the section 2026-12_rev17 of the changelog of
ai-slop-skill. The `GLOSSARY.md` of code-slop becomes a copy of it, without aliases of old terms. These terms differ
between the two glossaries and need one meaning first:

- finding and violation, which code-slop deprecates for issue, while ai-slop uses issue for an issue of a tracker;
- catalog, a term in code-slop and deprecated in ai-slop;
- gray-box test and layer-crossing test, each deprecated by the other glossary;
- runner, used in opposite ways;
- baseline guard, deprecated in code-slop but still used on four lines;
- general rule and decision record, deprecated in code-slop and listed as a term and a variant in ai-slop;
- hook command, which the glossary of ai-slop defines as the shell line of a configuration, while the glossary of
  code-slop has no entry and its documents, such as the README and ADRs 001, 017, 021, and 028, use it for the four
  commands that a hook calls.

## Checks and parsers

- The ADR check: `AdrStructure` compares an ADR with the sections, the metadata, and the statuses of the template of
  its repository, and a judge is to use the HTML comments of the template as its rubric. The ADRs in `doc/adr/` of
  seuhd-infra are the test cases.
- `MarkdownLines`, which `check-markdown` uses, and `CommentRules.slugs` of `check-comments` open or close a code
  block on each line that starts with three backticks or three tildes after any white space. They therefore read
  blocks otherwise than CommonMark 0.31.2, such as at a fence that is indented by 4 spaces, shorter, or of another
  character, at a fence line with an info string inside a block, and at a line that starts with a code span of three
  backticks. Both readers could use commonmark-java, as `ReportIssues` does since
  [ADR 030](adr/030-a-commonmark-parser-for-review-reports.md), in which the maintainer rejected own expressions for
  `ReportIssues`.
- `ReportIssues` reads no field name in a code span or in inline HTML, such as `` `Severity:` major ``, so an issue in
  that form below a bold line in place of its heading gives no issue and no refusal (ADR 030).
- The examples of `plugins/code-slop/profiles/yaml/comments/profile.toml` still cite Sall (2013) for the 7 minutes of a
  README.

## Branches

These branches of the clone of the maintainer hold commits that `feat/rev7`, whose tree the release commit of
2026-12_rev7 holds as one commit, does not contain: `backup/rev7-before-rebase`, `feat/adr-repositories`,
`feat/csv-files`, `fix/rev7-names-a1`, `fix/rev7-names-a2`, `fix/rev7-names-infra`, `fix/rev7-names-models`, and
`fix/rev7-names-skills`. Each needs a decision: merge a part into a later release, or delete it.
