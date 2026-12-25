# Which review record lets a push pass?

## Decision Metadata

### Status

Accepted

### Date

2026-12-22

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

[ADR 009](009-adversarial-review-before-a-push.md) requires a review record for each push to a repository that sets
`[review] required = true`. `check-push` decides by the records, so a record must name the reviewed change and the
status of each finding of the review. A rework that fixes the open findings changes the tree, so the record of the
rework must carry these findings with their new status. A rework often holds other work as well, while a follow-up has
one verifier for the whole rework.

## Considered Options

For the record of a review:

* A record per commit, linked into chains through `--previous`, in which an open finding blocks each commit from its own
  commit up to the record that closes it.
* A record of the base and the head of a change. A push passes with a record that starts at an allowed tree and ends at
  the tree of the pushed tip.
* A record of the base and the head of a change. A push passes with a record that ends at the tree of the pushed tip,
  wherever it starts.

For a rework of `[review] short-lines` changed lines or more:

* A follow-up without a limit on its size.
* A full review with `--previous`, which carries the findings of the previous record.

## Decision(s)

The second option for the record, and a full review with `--previous` for a large rework.

A record holds the base and the head of the reviewed change, each as a commit and its tree, the hash of the report, and
the status of each finding: open, closed in part, closed, or accepted. For a review of the working tree, the head is the
tree of the tracked and staged files, and the record also lists the untracked files of that working tree, each with the
hash of its content. A short review and a follow-up must have fewer than `[review] short-lines` changed lines, 100 by
default, without exempt changes, and `write-review-record` refuses a larger one. The guide "Small CLs" of the
engineering practices of Google (<https://google.github.io/eng-practices/review/developer/small-cls.html>) states:
"100 lines is usually a reasonable size for a CL".

`--previous <record>` names the record that a review continues. A follow-up must name one, a full review may, and a
short review must not. A review with `--previous` must start at the head of that record, and its own record starts at
the base of that record, so that it spans the whole change. It carries each finding of the previous record with the
status from its report, which must give a status to each of them, and the new findings of the report take the IDs after
the highest ID of that record. A follow-up counts its changed lines from the head of the previous record with its
untracked files, so it counts only the rework. A full review with `--previous` starts one verifier besides its
reviewers, with the brief of a follow-up without the review of the changed lines, because the reviewers check these
lines. A follow-up without a limit would give a change of any size in any file to one subagent.

`check-push` decides each ref of a push, and the head of a range `<base>..<head>`, by the tree of its tip. A pushed
commit is a commit that the ref, the default branch, and every remote of `[review] remotes` lack. An allowed tree is the
tree of the commit of the ref on the remote, the tree of a commit that the remote holds and that a pushed commit has as
its parent, or the empty tree when a pushed commit has no parent. A record ends at the tip when its head tree is the
tree of the tip. The record of a working tree also ends there when the tip adds some of these untracked files with the
same content. `check-push` then decides in this order:

1. When a record that ends at the tip has a finding that is open or closed in part, `check-push` refuses the push,
   unless another record that ends there names that record with `--previous`. A second review of the same change without
   `--previous` therefore leaves the push refused while a finding is open.
2. When a record starts at an allowed tree, ends at the tip, and has no such finding, the push passes.
3. When the change from an allowed tree to the tip holds only exempt changes, the push passes
   ([ADR 009](009-adversarial-review-before-a-push.md)).
4. Otherwise, `check-push` refuses the push and names a short or a full review by the number of changed lines.

With chains, each record depends on all others, and `check-push` has to follow every chain that reaches a commit. A
record that may start anywhere lets a push of many commits pass after a review of the last commit alone.

## Consequences

* The commits before the tip need no record of their own. A commit that adds a secret, which a later commit of the push
  removes, passes, so a repository that must keep secrets out of its history needs a tool that detects secrets, such as
  gitleaks.
* A rebase, a cherry-pick, a prefix of a reviewed range, and a merge of the remote after the review give the tip another
  tree, so they need a new review. A squash, a split, an empty commit, and a merge pass while the tip keeps the reviewed
  tree.
* Two records combine only through `--previous`. A reviewed change with an exempt change before or after it needs one
  review of both, in which the exempt change adds no changed lines.
* A new finding starts as open. Only the verifier of a follow-up or of a full review with `--previous` gives a finding
  the status `accepted`, when it confirms the reason for the risk acceptance.
* Several records may name the same record with `--previous`, and each of them carries the findings for itself.
* `show-review-plan --previous <record>` counts the changed lines as `write-review-record` does, and its line `type:`
  names a follow-up where it would name a short review. `review-rework` stops at a plan of `[review] short-lines`
  changed lines or more, and `review-diff --previous <record>` then runs the full review.
* Each record lies in `<git-common-dir>/code-slop/reviews/<id>/` with a copy of the report, and the ref
  `refs/code-slop/reviews/<id>` keeps its head. `check-push` ignores a record whose content or report no longer matches
  its hash, such as a record of an earlier release, with a note ([ADR 025](025-no-code-for-an-earlier-release.md)).
* `check-push` reads the trees and the parents of all pushed commits with one Git process, so the number of its Git
  processes does not grow with the number of commits or records.
