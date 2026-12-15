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

On 2026-12-04, the maintainer asked code-slop to enforce an adversarial review before each push, in every repository
that uses code-slop: "a diff should be adversarially reviewed before pushing. which means we should push
infrequently, remind the user from time to time to push and suggesting an adversarial review before pushing".

In seuhd-infra, `mise run check` passed on every change of that day, and only reviews by a fresh subagent found these
defects:

* a key comment of 1 MB that stopped all reports from a Mac;
* a key type read from the `.pub` file of another key;
* an old file of a refused message that silenced every later failure message of its unit;
* an install that stopped when `pmset -a autorestart 1` failed.

The same day, the review of the change for code-slop 2026-12_rev3 found one major and eight minor defects after CI and
the mutation tests had passed, and three later reviews found 7 more in the fixes. The skills `adversarial-review` and
`adversarial-review-diff` exist, but nothing records that a review ran, and nothing stops a push without one. Each
review took 6 to 23 minutes, so a repository pushes rarely, in batches.

An adversarial review of the first draft of this record found 26 defects (13 major), and this version addresses them.
In the draft, the agent could write the evidence and close the findings itself, several kinds of push skipped both
guards, the coverage by the patch id of each commit was bound to neither the range nor the tree, and each fix started
a full review again. A verification pass of the revision closed 14 of the 26 defects fully and 12 in part. It also
found 18 new ones (8 major), most of them ways around the check for an agent that attacks it.

### Threat model

The check guards against an agent that skips the review by default, under the pressure of a long task, or by a shortcut,
and against a person who forgets it. It does not guard against an agent that attacks the check. An agent that runs
commands under the account of the user can write any file of that account, including the hooks, the records, and the
code-slop jar, and no local check can prevent that. Against such an agent, the check makes a push without a review
visible to the user afterwards. The guard refuses the forms of a push, and of a change to the check, that an agent
writes in its work, and it asks the user about the forms that it cannot decide. On 2026-12-11, after the reviews c12 to
c23, the maintainer confirmed this boundary ([details](../review-before-a-push.md#threat-model)).

## Considered Options

* A review in CI after the push. CI needs an API key for a model and pays for each push, and the defects are public
  before the review.
* A trailer in the commit message that names the review. The review runs after the commits, so adding a trailer
  rewrites the history, and anybody can type one.
* A record per reviewed commit, keyed by its patch id (the first draft). A rebase keeps the patch ids under a tree that
  no review saw, and merges, empty commits, squashes, and reviews of the working tree have no patch id.
* A record per reviewed change of the tree, from a base tree to a head tree, which the session hooks witness, and a
  check of each push in the Git `pre-push` hook, with a guard on the commands of the agent that keeps Git from
  skipping the hook.

## Decision(s)

The last option. The evidence is bound to the trees that the reviewers saw, the agent hooks witness that the reviewers
ran, and Git gives the `pre-push` hook the exact range of each push.

[review-before-a-push.md](../review-before-a-push.md) describes the decision in detail, from the review record to the
review skills.

## Consequences

* A repository turns the check on with `[review] required = true`. On 2026-12-05, the maintainer decided that the next
  update of each consumer sets it, except in Coffee Kitty, where the students must notice nothing (ADR 013, K1).
  Coffee Kitty keeps the review skills.
* Each push of reviewed work costs one review, and each fix costs a verification pass. The record shows the cost of
  each, and the reminder makes larger batches the default.
* Only Claude Code witnesses a review. Codex sends the brief of a subagent in encrypted form, and pi does not pass the
  result of a subagent to its extension. A review in Codex or pi therefore gives an `unwitnessed` record, which
  `[review] witnessed = true` refuses.
* A record is local to its clone. A push of the same trees from another clone needs its own review, or a copy of the
  records folder.
* Where the prompt of a turn decides that a repository requires review records, the CLI parses every shell command of
  the turn before it runs, which adds 0.3 to 0.6 seconds to each command. Until 2026-12-11, the launcher refused some
  forms itself with a second parser in awk, and each full review of the guard found commands that the two parsers read
  differently. On that day, the maintainer chose a single parser.
* With the built-in shell and edit tools of a session that starts in a tree with the vendored hooks, an agent cannot
  push without a review in a form that the guard reads ([limits](../review-before-a-push.md#threat-model)). After a
  switch to a branch without the launcher, while `<git-common-dir>/code-slop/guard` exists, the registered command or
  the pi extension asks the user about each such call, or refuses it in Codex and in pi without a UI. A shell tool of an
  MCP server, a script that the guard cannot read, a mise or make task, another session or tool, and a person with
  `git push --no-verify` can push without a review. The reflog check names such a push after the next shell command, at
  the end of the turn, or at the next prompt, if the push left an entry in a reflog of `refs/remotes/` of this clone,
  which a push to a URL or from another clone does not.
* The headings in section 3 of the report template get ids, which `review-record` reads, and sections 6 ("Questions")
  and 8 ("Outside the diff") do not hold findings. The tests use four review reports as data
  ([details](../review-before-a-push.md#record)).
