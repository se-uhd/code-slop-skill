# How does a review keep its fixes small?

## Decision Metadata

### Status

Accepted

### Date

2026-12-27

### Involved

* Sebastian Baltes (request and decision)
* Claude Opus 5.6 (implementation)

## Context

A push needs a review without an open finding ([ADR 027](027-a-record-of-the-pushed-tip.md)), and each fix of a finding
needs a review of its own. Each reviewer starts from the assumption that the code has defects. A rework can therefore
add code for ever rarer cases, and this code then gets findings of its own.

A branch of code-slop with fixes of its tests showed this on 2026-12-26. After its first 6 commits, it had 79 added
lines in the program, the build scripts, and the plugin. Eleven rounds of review led to 33 more commits and to 619 added
lines (`git diff --shortstat` from the base of the branch). The maintainer called this overengineering and asked for a
cleanup. The branch then had 6 commits again. Some findings were about defects that the released version also had, and
no step of the skills told the author to leave them to the maintainer.

## Considered Options

* A limit on the added lines of a rework, which a command checks. A number of lines does not show whether the request
  needs them, and the limit is one more tool to maintain.
* No review of the minor findings of a rework. Among the minor findings of this branch were real defects, such as a file
  that a review left out without a message.
* A rule against unneeded code, a choice before each fix, and a point at which the rework stops, as instructions in the
  skills.

## Decision(s)

The third option:

* The rule `speculative-generality` makes code for a case that no requirement names a finding, so that a reviewer can
  ask for less code.
* A defect that the base of the change has in the same way is not a finding of the change, unless the change claims to
  fix it, fixes the same cause at another place, or makes it worse. The report lists it outside the diff, and the
  maintainer decides whether a separate change fixes it.
* For each finding, the author takes out the code when no requirement needs it, or else fixes the cause with the
  smallest change. Only the user can agree to leave a finding as it is.
* The author looks for one change that removes the shared cause of several findings. Before the next review, the author
  compares the version without the fix and the new one on more inputs than the reported ones. The fixes of this branch
  broke inputs that worked in the released version in two rounds, and only the reviewers found them.
* The rework stops when a new finding is about code that the rework added. The author then compares the whole change
  with its requirements, names the code that none of them needs, and asks the user before another change.

## Consequences

* A known defect of the base no longer stops a push. It stays in the program until the maintainer decides about it, so
  the answer of the review has to name it.
* The rules are instructions, and no command checks that an agent follows them.
* The effect of the instructions on the size of a rework is not measured.
