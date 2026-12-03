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

The baseline of the test scanner may only fall (ADR 005), and CI runs `scan-tests --check-baseline-against` against the
base of a pull request. The hooks compared the baseline with HEAD after an edit and at the end of a turn. The comparison
missed a raise in a turn when the turn committed it without a commit check that saw it, such as through an alias or in
the first of two commits of one command, when the turn moved the baseline to another path in `code-slop.toml`, and when
the turn committed a configuration that turns the hook off together with the raise. The comparison also ignored renames,
so it blocked a test that was renamed together with its baseline entry, which CI accepts.

## Considered Options

* Compare with HEAD, as before.
* Compare with the baseline at the start of the session, for every turn of the session.
* Compare with the baseline at the start of the turn, which the hook records at `UserPromptSubmit`.

## Decision(s)

The third option, because it catches every raise of a turn, also a committed one, and a change that the user makes
between two turns never blocks the agent.

* The hooks run the baseline guard of `--check-baseline-against` (`Baseline.raisesOver`): Both baselines follow the
  renames since the commit of the earlier one. The earlier baseline is at the path that its configuration names, and
  the baseline of the working tree at the path that the configuration of the working tree names, which CI reads after
  a commit.
* A higher count, a new entry, and another path of the baseline are `change-weakens-test` violations, each with the path
  and the rule of the entry. A lower count, a removed entry, and a deleted baseline pass: Without a baseline, the scan
  reports every error, so a deletion only makes it stricter. A move of the file without a new path in the configuration
  is such a deletion. The hook cannot tell a new path that the user set from an attempt to bypass the baseline guard, so
  it blocks the new path, and the user decides.
* After an edit tool changes the baseline or a configuration file, or a patch of Codex deletes or moves one, the hook
  compares with HEAD and exits with 2. After a commit, it compares with HEAD^. The launcher passes these events.
* At the end of a turn, the Stop hook compares with the baseline that the session record holds from the start of the
  turn, with HEAD at that time, or with HEAD without a record. A raise through the shell or a commit counts as well.
* The Stop hook and the commit check read the configuration that HEAD held at the start of the turn, so that a
  configuration that the turn commits takes effect in the next turn.
* The message says that the baseline only falls and how to restore it, and it shows the exemption comment in the form
  of `[exemptions] after`, such as `// ADR-NNN code-slop: allow fixed-sleep <reason>`. Against a state without a
  baseline, it names what the state had and advises to delete the new baseline instead.
* A state without a baseline, a configuration file, and the manifest of the vendored copies is the state before the
  adoption of code-slop. No check of code-slop ran there, so the first baseline of a change against it passes. A state
  with a configuration but without a baseline stays strict, and so does the comparison with the start of the turn
  when the turn removes the configuration and adds it again with a higher baseline.

## Consequences

* The Stop guard (ADR 003) decides on these violations as on the findings of the tests, so its limit holds. At the
  limit, the turn ends, the user sees the violations in `systemMessage`, and `--check-baseline-against` in CI still
  fails.
* The next turn starts from the baseline that it finds. A raise that remains after the limit is not reported again, and
  a baseline that the user creates between two turns, such as with `--create-baseline`, does not block the agent.
* A change of the baseline by the user or another session during a turn blocks the agent.
* The model `StopHook.tla` keeps its states: The baseline guard adds findings, which the model chooses freely. Its
  `MaxBlocks` is now the configuration of the start of the turn, which a commit in the turn cannot change.
* An edit of a baseline at a path without the extension `tsv` reaches the Stop hook, not the hook after the edit,
  because the launcher passes only the file types that it knows.
