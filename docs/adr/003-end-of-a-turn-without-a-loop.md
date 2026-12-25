# How does `check-changed-files` block the end of a turn without a loop?

## Decision Metadata

### Status

Accepted

### Date

2026-12-22

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

`check-files` reports the findings in the files that an edit changed, but an agent can ignore them and end its turn. A
consumer therefore calls `check-changed-files` from a hook that its agentic coding tool runs when the agent ends a turn,
such as the hook event `Stop` of Claude Code and Codex. The command checks the changed files of the worktree, and its
exit code 1 makes the hook block the end of the turn, so the agent works on. A command that blocks as long as findings
remain keeps an agent running forever when the agent cannot or will not fix a finding.

The commands read no hook event ([ADR 017](017-commands-without-knowledge-of-the-clients.md)), so `check-changed-files`
cannot read a field such as `stop_hook_active`, which Claude Code and Codex set after a block. It gets only the ID of
the session through `--session <id>`.

## Considered Options

* Block once per turn, which needs a field of the hook event that marks a continued turn.
* Block as long as findings remain.
* Block while the findings change, at most a fixed number of times after each prompt of the user, which needs an event
  that marks a prompt.
* Block once, and then again only while the findings fall to a strict subset of those of the last block.

## Decision(s)

The fourth option, because an agent that fixes the findings one by one gets the next block, an agent that makes no
progress stops after one block, and the rule needs only the session ID and the findings.

* With `--session <id>`, `check-changed-files` blocks when the changed files have findings and the state of the session
  holds no block. It blocks again only when the findings are a strict subset of those of its last block. It compares the
  findings by their rows, with path, line, and message, so fewer findings that moved to other lines are not a strict
  subset. The blocks in a row are therefore at most as many as the findings of the first of them.
* A call that does not block exits with 0, prints the remaining findings under the heading `remaining-issues`, and
  deletes the hashes of the last block, so that the first call of the next turn can block again.
* The state of a session holds the SHA-256 of each finding of the last block (`blocked`) in `session-<hash>.json` of the
  folder `code-slop` in the common Git directory, which all worktrees of a repository share. A call without its state
  acts as the first call of its session.
* Without `--session`, the command exits with 1 for every finding, as a check in a script does.
* With `[hook] review-documents`, the question about each new Markdown file
  ([ADR 014](014-timeless-documentation.md)) is a finding of the same call. It follows the same rule, and a block
  names each file once per session.
* The TLA+ model `cli/src/test/tla/CheckChangedFiles.tla` describes the rule. For the sets of findings `{1, 2, 3}`,
  `{}`, and `{1}`, TLC checks that every attempt to end a turn ends it eventually, that the blocks in a row stay within
  the bound, and that a turn with findings ends only after a block. The task `checkModels` runs
  `scripts/check-models.sh` in `gradle check`.

## Consequences

* An agent that fixes one finding per block gets as many blocks as the first block has findings.
* A finding that the agent cannot fix ends the turn after one block, because the findings stay the same, and the user
  sees the remaining findings.
* A turn in which the agent adds a finding while it fixes another ends without a further block, because the findings are
  no longer a subset of those of the last block.
* `gradle check` runs TLC, which needs the jar `tla2tools` that `mise.toml` pins.
