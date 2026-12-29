# How do the checks keep a change from raising the baseline?

## Decision Metadata

### Status

Accepted

### Date

2026-12-27

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

The counts of the baseline may only fall ([ADR 005](005-suppressions-and-baseline.md)). `update-baseline` refuses to
raise a count, but a change can still edit the file, add an entry, move the baseline to another path in the
configuration file, or commit a raise together with a configuration that turns the check off. A check has to report
each of these before the change reaches the default branch. It must not block a change that lowers a count, renames a
test file together with its entry, or adopts code-slop.

## Considered Options

* Compare with the baseline at the start of a turn, which a hook records at the event that marks that start.
* Compare only in CI, with the base of a pull request.
* Compare in each check with the state before the change: with HEAD in `check-files` and `check-changed-files`, with
  the parent of a commit in `scan-commit-tests`, which the Git hook `post-commit` runs, and with the base of a pull
  request in `check-baseline` in CI.

## Decision(s)

The third option. The commands read no hook event, such as the event that marks the start of a turn
([ADR 017](017-commands-without-knowledge-of-the-clients.md)), while Git holds a base for each step of a change: HEAD
for an edit, the parent for a commit, and the base branch for a pull request. A comparison only in CI would report a
raise after the push, when the agent that made it has ended its turn.

* `Baseline.raisesOver` compares the baseline in the working tree with an earlier one, after both take the new paths
  of the files that Git reports as renamed since the earlier commit. A test file that a change renames together with
  its entry therefore passes.
* A higher count, a new entry, and a new path of the baseline are findings of `workaround`, with the kind
  `raised-baseline-count` or `moved-baseline`. A new path that the user set and a new path that bypasses the check
  look the same, so the check reports each new path and leaves the decision to the user.
* A lower count, a removed entry, and a deleted baseline pass, because without a baseline the scan reports every error,
  which is stricter. Moving the file without a new path in the configuration counts as such a deletion.
* The baseline of a commit lies at the path that the configuration file of the commit sets, and the baseline in the
  working tree at the path that the configuration file in the working tree sets. For every other setting, the commands
  for the hooks read the configuration of HEAD and `scan-commit-tests` that of the parent, so a commit that turns a
  check off is still checked with the configuration before it.
* `check-changed-files` compares even when no file changed, because a shell command can raise the baseline.
  `check-files` and `scan-commit-tests` compare when the change includes the baseline or a configuration file.
* A commit that holds neither a baseline nor a configuration file comes from before the adoption of code-slop
  (`BaselineGuard.State.adopted`). No check of code-slop ran there, so a change against it may add any baseline. A
  commit with a configuration file but without a baseline allows no error.
* `check-baseline` exits with 2 when the base holds a baseline or a configuration file that Git cannot read, such as
  after a failed fetch in a partial clone. Without this exit code, the base would count as one from before the adoption,
  and a raise would pass, or every entry of the baseline would count as a raise.
* The message holds the rule that the counts only fall, the steps to restore the baseline, and the suppression comment
  in the form that `[suppressions] after` sets. Against a commit that set up code-slop without a baseline, the message
  advises deleting the new baseline.
* The same comparison reports a configuration that checks less than the earlier one, such as one that turns a rule
  off, as `loosened-configuration` ([ADR 021](021-one-table-that-switches-the-rules.md)).

## Consequences

* Git ignores the exit code of `post-commit`, so a commit that raises the baseline stays. `post-commit` prints the
  findings with the advice to amend the commit, and `check-baseline` in CI fails the pull request.
* After such a commit, `check-changed-files` compares with the new HEAD and no longer reports the raise.
* While the agent works, a raise of the baseline by the user or by another session in the same checkout blocks the end
  of a turn. A raise from before the start of the session does not
  ([ADR 016](016-issues-that-the-hook-commands-report.md)).
* A consumer must run `check-baseline` in its CI with the base of each pull request, in a checkout that holds the
  history up to that base, such as with `fetch-depth: 0`. A base that does not resolve fails the command with exit
  code 2.
