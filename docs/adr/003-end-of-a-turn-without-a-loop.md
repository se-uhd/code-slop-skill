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

`check-files` reports the issues in the files that an edit changed, but an agent can ignore them and end its turn. A
consumer therefore calls `check-changed-files` from a hook that its client runs when the agent ends a turn, such as
the hook event `Stop` of Claude Code and Codex. The command checks the changed files of the worktree, and its exit
code 1 makes the hook block the end of the turn, so the agent works on. A command that blocks as long as issues remain
keeps an agent running forever when the agent cannot or will not fix an issue.

The commands read no event of a client ([ADR 017](017-commands-without-knowledge-of-the-clients.md)), so
`check-changed-files` cannot read a field such as `stop_hook_active`, which Claude Code and Codex set after a block. It
gets only the ID of the session through `--session <id>`.

## Considered Options

* Block once per turn, which needs a field of the client event that marks a continued turn.
* Block as long as issues remain.
* Block while the issues change, at most a fixed number of times after each prompt of the user, which needs an event
  that marks a prompt.
* Block once, and then again only while the issues fall to a strict subset of those of the last block.

## Decision(s)

The fourth option, because an agent that fixes the issues one by one gets the next block, an agent that makes no
progress stops after one block, and the rule needs only the session ID and the issues.

* With `--session <id>`, `check-changed-files` blocks when the changed files have issues and the state of the session
  holds no block. It blocks again only when the issues are a strict subset of those of its last block. It compares the
  issues by their rows, with path, line, and message, so fewer issues that moved to other lines are not a strict
  subset. The blocks in a row are therefore at most as many as the issues of the first of them.
* A call that does not block exits with 0, prints the remaining issues under the heading `remaining-issues`, and
  deletes the hashes of the last block, so that the first call of the next turn can block again.
* The state of a session holds the SHA-256 of each issue of the last block (`blocked`) in `session-<hash>.json` of the
  folder `code-slop` in the common Git directory, which all worktrees of a repository share. A call without its state
  acts as the first call of its session.
* Without `--session`, the command exits with 1 for every issue, as a check in a script does.
* With `[hook] review-documents`, the question about each new Markdown file
  ([ADR 014](014-timeless-documentation.md)) is an issue of the same call. It follows the same rule, and a block
  names each file once per session.
* The TLA+ model `cli/src/test/tla/CheckChangedFiles.tla` describes the rule. For the issue sets `{1, 2, 3}`, `{}`, and
  `{1}`, TLC checks that every attempt to end a turn ends it eventually, that the blocks in a row stay within the bound,
  and that a turn with issues ends only after a block. The task `checkModels` runs `scripts/check-models.sh` in
  `gradle check`.

## Consequences

* An agent that fixes one issue per block gets as many blocks as the first block has issues.
* An issue that the agent cannot fix ends the turn after one block, because the issues stay the same, and the user
  sees the remaining issues.
* A turn in which the agent adds an issue while it fixes another ends without a further block, because the issues are
  no longer a subset of those of the last block.
* `gradle check` runs TLC, which needs the jar `tla2tools` that `mise.toml` pins.
