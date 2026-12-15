# How do the hooks keep a turn from raising the baseline?

## Decision Metadata

### Status

Accepted

### Date

2026-11-27

### Involved

* Sebastian Baltes (decision)
* Claude Code (analysis and implementation)

## Context

The counts in the baseline of the test scanner may only fall (ADR 005), and CI runs
`scan-tests --check-baseline-against` with the base of a pull request. The hooks compared the baseline with HEAD after
an edit and at the end of a turn. This comparison missed a raise that the turn committed without a commit check that
saw it, such as through an alias or in the first of two commits of one command. It also missed a raise when the turn
moved the baseline to another path in `code-slop.toml`, or when the turn committed the raise together with a
configuration that turns the hook off. The comparison also ignored renames, so it blocked a test that was renamed
together with its baseline entry, which CI accepts.

## Considered Options

* Compare with HEAD, as before.
* Compare with the baseline at the start of the session, for every turn of the session.
* Compare with the baseline at the start of the turn, which the hook records at `UserPromptSubmit`.

## Decision(s)

The third option, because it catches every raise in a turn, including a committed one, and a change that the user
makes between two turns never blocks the agent.

* The hooks run the baseline guard of `--check-baseline-against` (`Baseline.raisesOver`). Both baselines follow the
  renames since the commit of the earlier baseline. The earlier baseline is at the path in its own configuration.
  The baseline in the working tree is at the path in the configuration in the working tree, which CI reads after a
  commit.
* A higher count, a new entry, and a new path of the baseline are `change-weakens-test` violations, each with the path
  and the rule of the entry. A lower count, a removed entry, and a deleted baseline pass, because without a baseline the
  scan reports every error, which is stricter. Moving the file without a new path in the configuration counts as such a
  deletion. The hook cannot distinguish a new path that the user set from an attempt to bypass the baseline guard, so it
  blocks the new path and leaves the decision to the user.
* After an edit tool changes the baseline or a configuration file, or a Codex patch deletes or moves one, the hook
  compares with HEAD and exits with 2. After a commit, it compares with HEAD^. The launcher passes these events.
* At the end of a turn, the Stop hook compares with the baseline and HEAD that the session record saved at the start of
  the turn, or with HEAD when there is no record. A raise through the shell or a commit counts as well.
* The Stop hook and the commit check read the configuration that HEAD held at the start of the turn, so that a
  configuration that the turn commits takes effect in the next turn.
* The message holds the rule that the baseline may only fall and the steps to restore it. It shows the exemption comment
  in the form that `[exemptions] after` sets, such as `// ADR-NNN code-slop: allow fixed-sleep <reason>`. When the
  earlier state has no baseline, the hook names in the message what that state had and advises deleting the new
  baseline instead.
* A state without a baseline, a configuration file, and the manifest of the vendored copies is the state before the
  repository adopted code-slop. No code-slop check ran there, so the first baseline of a change against such a state
  passes. A state with a configuration but without a baseline stays strict. So does the comparison with the start of
  the turn when the turn removes the configuration and adds it again with a higher baseline.

## Consequences

* The Stop guard (ADR 003) treats these violations like the findings in tests, so its limit holds. At the limit, the
  turn ends, the user sees the violations in `systemMessage`, and `--check-baseline-against` in CI still fails.
* The next turn starts from the baseline that it finds. A raise that remains after the limit is not reported again, and
  a baseline that the user creates between two turns, such as with `--create-baseline`, does not block the agent.
* A change of the baseline by the user or another session during a turn blocks the agent.
* The model `StopHook.tla` keeps its states, because the baseline guard only adds findings, which the model already
  chooses freely. Its `MaxBlocks` now stands for the configuration at the start of the turn, which a commit in the turn
  cannot change.
* The launcher passes only the file types in its lists, so an edit of a baseline at a path without the extension `tsv`
  reaches only the Stop hook, not the hook after the edit.
