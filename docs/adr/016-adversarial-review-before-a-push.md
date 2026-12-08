# How does each push get an adversarial review of its changes?

## Decision Metadata

### Status

Accepted

### Date

2026-12-05

### Involved

* Sebastian Baltes (request and decision)
* Claude Code (analysis and implementation)
* The session seuhd-infra-7f (requirements and suggestions for the review skills)

## Context

On 2026-12-04, the maintainer asked that code-slop enforce an adversarial review before changes are pushed, in each
repository that uses code-slop: "a diff should be adversarially reviewed before pushing. which means we should push
infrequently, remind the user from time to time to push and suggesting an adversarial review before pushing".

In seuhd-infra, `mise run check` passed on every change of that day, and only reviews by a fresh subagent found the
defects: a key comment of 1 MB that stopped all reports of a Mac, a key type read from the `.pub` file of another key,
an old file of a refused message that silenced every later failure message of its unit, and an install that stopped
when `pmset -a autorestart 1` failed. The same day, the review of the change for code-slop 2026-12_rev3 found a major
defect and eight minor ones after CI and the mutation tests had passed, and three later reviews found 7 more in the
fixes. The skills `adversarial-review` and `adversarial-review-diff` exist, but nothing records that a review ran, and
nothing stops a push without one. The reviews took 6 to 23 minutes each, so a repository pushes rarely, in batches.

An adversarial review of the first draft of this record found 26 defects (13 major). This version takes the fixes of
that review: The agent could write the evidence and close the findings itself, several kinds of push skipped both
guards, the coverage by the patch id of each commit was bound to neither the range nor the tree, and each fix started a
full review again. A verification pass of the revision closed 14 of the 26 defects and 12 in part, and found 18 new
ones (8 major), most of them ways around the check for an agent that attacks it.

### Threat model

The check guards against an agent that skips the review by default, under the pressure of a long task, or by a
shortcut, and against a person who forgets it. It does not guard against an agent that attacks the check: An agent
that runs commands under the account of the user can write any file of that account, also the hooks, the records, and
the jar of code-slop, and no local check can prevent that. Against such an agent, the check makes a push without a
review visible to the user afterwards. The guard refuses the forms of a push and of a change of the check that it can
read, and it names the others to the user.

## Considered Options

* A review in CI after the push. CI needs a key of a model and pays for each push, and the defects are public before
  the review.
* A trailer in the commit message that names the review. The review runs after the commits, so a trailer needs a
  rewrite of the history, and anybody can type it.
* A record per reviewed commit, by its patch id (the first draft). A rebase keeps the patch ids under a tree that no
  review saw, and merges, empty commits, squashes, and reviews of the working tree have none.
* A record per reviewed change of the tree, from a base tree to a head tree, which the hooks of the session witness,
  and a check of each push in the `pre-push` hook of Git, with a guard of the agent that keeps Git from skipping it.

## Decision(s)

The last option. The evidence is bound to the trees that the reviewers saw, the hooks of the agent witness that the
reviewers ran, and Git gives the `pre-push` hook the exact range of each push.

The parts of the decision, from the record of a review to the review skills, are in
[review-before-a-push.md](../review-before-a-push.md).

## Consequences

* A repository turns the check on with `[review] required = true`. The next update of each consumer sets it, except in
  Coffee Kitty, whose students must notice nothing (ADR 013, K1). The maintainer decided this on 2026-12-05. Coffee
  Kitty keeps the review skills.
* Each push of reviewed work costs one review, and each fix a verification pass. The record shows the cost of each,
  and the reminder makes larger batches the default.
* Only Claude Code witnesses a review. Codex sends the brief of a subagent encrypted, and pi passes no result of a
  subagent to its extension, so a review in Codex or pi gives an `unwitnessed` record, which `[review] witnessed = true`
  refuses.
* A record is local to its clone. A push from another clone of the same trees needs its own review, or a copy of the
  folder of the records.
* An agent that pushes with the tools of the session cannot push without a review. A script, a task of mise or make,
  and a person with `git push --no-verify` can, and the check of the reflogs names such a push in the next turn where
  it updated a remote-tracking ref of this clone. A push to a URL and a push from another clone leave no such entry.
* The report template gets ids in the headings of section 3, which `review-record` reads, and sections 6 ("Questions")
  and 8 ("Outside the diff") hold no findings.
* The tests use four review reports, each converted to the template, as data: the review of code-slop 2026-12_rev3
  as a full review, the review of 2026-12-05 of a fix for a test in a loop as a short review, pass 2 of the SSH key
  scan of seuhd-infra as a verification pass, and the findings of the Mac agent of seuhd-infra of 2026-12-04, whose
  evidence is in fenced code blocks (`cli/src/test/resources/variants/review/`).
