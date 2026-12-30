# How does `check-changed-files` block the end of a turn without a loop?

## Decision Metadata

### Status

Accepted

### Date

2026-12-27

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
* Block once, and then again only when a finding of the last block is gone and no finding is new, where a finding on
  another line counts as new.
* Block once, and then again only when a finding of the last block is gone and no finding is new, whatever the lines of
  the findings.

## Decision(s)

The fifth option. An agent that fixes one finding gets the next block for the others, and an agent that makes no
progress stops after one block. The rule needs only the session ID and the findings. With the fourth option, a fix that
moves the next finding to another line would end the turn with that finding open.

* With `--session <id>`, `check-changed-files` blocks when the files that changed in the session have findings and the
  state of the session holds no block. It then compares how many findings each worktree, path, kind, and message has
  with its last block. It blocks again only when no count is higher and at least one count is lower. The number of
  findings falls with each further block, so the blocks in a row are at most as many as the findings of the first of
  them.
* A call takes several worktrees of a repository, one `--root` for each, and compares their findings together. With one
  call for each worktree, the turn would go on after a block for the first worktree, although the call for the second
  one deletes its hashes. The next call for the second worktree would then block again, and the two could alternate
  forever.
* The findings in the other changed files never block and do not count in this comparison.
  [ADR 016](016-issues-that-the-hook-commands-report.md) states how the command tells the files apart.
* A call that does not block exits with 0, or with 2 after a failed Git call. It prints the remaining findings under the
  heading `remaining-issues`, which the hook command shows to the user
  ([ADR 017](017-commands-without-knowledge-of-the-clients.md)). It deletes the hashes of the last block, so that the
  first call of the next turn can block again.
* The state of a session holds one SHA-256 for each finding of the last block (`blocked`), of its worktree, path, kind,
  and message. Equal findings give equal hashes, which the command counts. The state is in `session-<hash>.json` of the
  folder `code-slop` in the common Git directory, which all worktrees of a repository share. A call without its state
  acts as the first call of its session.
* Without `--session`, the command exits with 1 for every finding, as a check in a script does.
* With `[hook] review-documents`, the question about each new Markdown file that changed in the session
  ([ADR 014](014-timeless-documentation.md)) is a finding of the same call. It follows the same rule, and a block
  names each file once per session.
* The TLA+ model `cli/src/test/tla/CheckChangedFiles.tla` describes the rule with a count for each key, which stands for
  a worktree, a path, a kind, and a message. For three keys with up to two findings each, for no key, and for one key
  with up to one finding, TLC checks that every attempt to end a turn ends it eventually, that the blocks in a row stay
  within the bound, and that a turn with findings ends only after a block. The task `checkModels` runs
  `scripts/check-models.sh` in `gradle check`.

## Consequences

* An agent that fixes one finding per block gets as many blocks as the first block has findings, also when a fix moves
  the other findings to other lines.
* A finding that the agent cannot fix ends the turn after one block, because the counts stay the same.
* A turn in which the agent adds a finding while it fixes another ends without a further block, because a count is
  higher than at the last block.
* A finding counts as new when a number in its message changes, such as the number of assertions after a partial fix or
  the line of a syntax error in `code-slop.toml`. The turn then ends with this finding open.
* `gradle check` runs TLC, which needs the jar `tla2tools` that `.config/code-slop/mise.toml` pins.
