# How does each push get an adversarial review of its changes?

## Decision Metadata

### Status

Accepted

### Date

2026-12-27

### Involved

* Sebastian Baltes (request and decision)
* Claude Opus 5.5 (implementation)

## Context

The maintainer asked that code-slop enforce an adversarial review before each push in every consumer: "a diff should
be adversarially reviewed before pushing. which means we should push infrequently". On 2026-12-04 in seuhd-infra,
`mise run check` passed on every change, and only reviews by a fresh subagent found four defects, such as a key comment
of 1 MB that stopped all reports from a Mac. A review skill alone records nothing, so nothing stops a push without a
review.

### Threat model

The threat model covers a careless agent, which skips the review by default, under the pressure of a long task, or by a
shortcut, and a person who forgets the review. It does not cover an agent that attacks the check. An agent that runs
commands under the account of the user can write any file of that account, such as a Git hook, a review record, or the
code-slop jar, so no local check can stop such an agent. In a repository that requires review records,
`check-shell-command` and `check-git-directory-paths` refuse the commands with which a careless agent skips the
`pre-push` hook or writes into the records folder ([ADR 015](015-refusals-that-protect-the-push-check.md)).

## Considered Options

* A CI job that reviews each push after it reaches the remote. The job needs an API key of a model provider, each push
  costs a paid model run, and the defects are public before the review.
* A trailer in the commit message that names the review. The review runs after the commits, so adding a trailer
  rewrites the history, and anybody can type one.
* A record per reviewed commit, keyed by its patch ID. A rebase keeps the patch IDs while the trees of the commits
  change, and merges, empty commits, squashes, and reviews of the working tree have no patch ID.
* A record per reviewed change of the tree, from a base tree to a head tree, and a check of each push in the Git
  `pre-push` hook, with refusals of the commands that skip the hook.

## Decision(s)

The last option, because a record names the trees that the reviewers read, and Git gives the `pre-push` hook the exact
range of each push. [ADR 027](027-a-record-of-the-pushed-tip.md) states what a record holds and which record lets a
push pass.

* A repository turns the check on with `[review] required = true`. `check-push` reads `[review]` from the commit of the
  ref on the remote and from the default branch that the remote advertises, and it applies the stricter rules of both,
  so that a pushed commit cannot turn off the check of its own push. When none of them sets `required`, `check-push`
  passes the push with a note, since the installed hook then checks nothing. `required = false` turns the note off.
* The refusals of ADR 015 apply where the configuration of HEAD, of the upstream commit, or of the default branch of a
  remote requires records, so that neither a commit of the agent nor an old branch turns them off. A configuration that
  the clone cannot read without a fetch, that is not TOML, or with a `required` of another type counts as one that
  requires records, and `check-push` stops on such a configuration and names its commit.
* A consumer runs `check-push` from its own Git hook `pre-push`, which holds one line after `#!/bin/sh`:
  `exec sh <plugin-dir>/hooks/pre-push "$@"`. A mise `[hooks] postinstall` that sets `core.hooksPath` turns the hook
  on. No command of code-slop writes or reads the hook, and `check-changed-files` notes `disabled-git-hooks` when Git
  does not use the hooks folder of the repository.
* In code-slop itself, `.githooks/pre-push` runs the push check of the release that the repository pins, never the jar
  of the checkout, and it stops while the wrapper script differs from HEAD, so that a change of the check cannot decide
  its own push.
* `check-push` runs the jar that the remote commit pins whenever that jar differs from the running one, so that a pushed
  commit cannot change the code of the check either. It fails with `missing-pinned-jar` when mise has not installed
  that jar. `check-push <base>..<head>` checks the head of a range with the running jar and the configuration of the
  base.
* `review-diff` and `review-rework` end with `write-review-record`, which writes the record into
  `<git-common-dir>/code-slop/reviews/`. `write-review-record` reads the findings from the headings `### I<n>.` in
  section 3 of the report, and the sections "Questions" and "Outside the diff" must hold no finding. It reads the report
  with a CommonMark parser ([ADR 030](030-a-commonmark-parser-for-review-reports.md)) and refuses a report whose
  section 3 holds another heading, a field line outside a finding or twice in one finding, or a code fence that no line
  closes, so that the record holds each finding of the report.
* The author of a rework can propose that a finding stay unfixed, with a reason. A follow-up states the finding as
  `accepted` only when its verifier confirms the reason. A maintainer who accepts a risk that the verifier did not
  confirm pushes from a terminal, where no refusal applies.
* A record shows what the report of the review states (ADR 027), not that the subagents of the review ran.

## Consequences

* Every consumer must set `required = true` except the repository of a course, since its students must notice nothing
  ([ADR 001](001-one-jar-for-the-hooks-and-checks.md)). Such a repository can still offer the review skills.
* Each push of reviewed work costs one review, and each rework costs a follow-up, so a repository pushes in larger
  batches.
* A push needs no record when each of its changes is exempt. A binary file is exempt. So are a vendored file with the
  text that the jar of the check writes, a later version with its checksum in the code-slop pin of a mise configuration,
  later versions of the code-slop components in `gradle/verification-metadata.xml`, and a path of `[review] exempt` when
  each changed line matches the pattern of its entry, if the entry has one. The configuration file and a Git hook always
  need a review, also as binary files.
* The check of the exempt changes reads a diff without the settings that change its text, such as an external diff
  program, a text conversion, or an ignored submodule, and it reads `gradle/verification-metadata.xml` as the XML
  parser of Gradle reads it. A rule for the changed lines accepts no file whose mode changes or differs from 100644,
  and no line with a carriage return, at which a reader of the file can end a line where Git does not.
* A record is local to its clone. A push of the same trees from another clone needs its own review, or a copy of the
  records folder. `check-push` refuses a pushed ref below `refs/code-slop/`, which holds a local ref for each record.
* An agent can push without a review through a form that the refusals of ADR 015 do not read, such as a script, an
  alias, a shell tool of an MCP server, or a branch without the hook, and so can a person with `git push --no-verify`.
  No command looks for such a push afterwards. On 2026-12-22, the maintainer removed the commands that reported such a
  push, a change of the hooks, and unpushed commits, 697 lines in all. Within the threat model, the refusals of ADR 015
  and the `pre-push` hook protect a push. `check-push <base>..<head>` checks a pushed range on request, in the clone
  that holds its records.
