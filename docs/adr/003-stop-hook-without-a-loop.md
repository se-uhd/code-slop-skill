# How does the Stop hook block the end of a turn without keeping the agent running forever?

## Decision Metadata

### Status

Accepted, amended by [ADR-010](010-files-that-a-turn-touched.md), amended by
[ADR-018](018-a-reply-that-leaves-work-for-later.md)

### Date

2026-11-27

### Involved

* Sebastian Baltes (decision)
* Claude Code (analysis and implementation)

## Context

The hook after an edit returns the findings of a test file to the agent, but the agent can ignore them and end the
turn. A Stop hook can refuse the end of the turn while the tests that the agent edited have findings. Claude Code and
Codex then continue the agent with `stop_hook_active` set in the next Stop event, and they do so again at every block.
pi has no such field, and its extension continues a run with `agent_before_settle`. A hook that blocks while findings
remain keeps an agent running forever when the agent cannot or will not fix a finding.

## Considered Options

* Block only without `stop_hook_active`, so at most once per turn.
* Block while findings remain, with no limit.
* Block while the findings change, at most a fixed number of times after a prompt of the user.

## Decision(s)

The third option, because an agent that fixes findings one by one gets the next ones, and an agent that makes no
progress stops.

* Without `stop_hook_active`, a turn starts a new count, and the hook blocks once.
* With `stop_hook_active`, the hook blocks again only when the findings differ from those of its previous block.
* At most `stop-blocks` blocks (default 3) follow a prompt of the user. Then the hook lets the turn end and shows the
  remaining findings to the user as `systemMessage`. With 0 or less, the hook never blocks and only shows them.
* The hook keeps the count and a hash of the findings per session in `<common-dir>/code-slop/stop-<session>`, which all
  worktrees of a repository share. [ADR 010](010-files-that-a-turn-touched.md) defines which test files it scans.
* When the hook lets a turn end with `stop_hook_active`, it keeps the count, because the run can go on without a
  prompt: Another Stop hook of Claude Code or Codex blocks, or another extension of pi continues the run.
* The pi extension sets `stop_hook_active` after its own block and clears it on input of the user (the sources
  `interactive` and `rpc`), not on the input of another extension and not when the hook lets the run end.
* The model `cli/src/test/tla/StopHook.tla` checks with TLC, for `stop-blocks` of 0, 1, and 3, that at most
  `stop-blocks` blocks follow a prompt of the user, also when the run goes on without one, and that every attempt to end
  a turn ends it, whatever the agent does with the findings. Without the two limits, TLC finds a behavior in which the
  turn never ends, and with a count that starts again after an allowed end, a behavior with more blocks than the limit.

## Consequences

* An agent gets up to three chances to fix the tests of a turn, and the user sees what remains.
* A finding that the agent cannot fix ends the turn after one block, because the findings do not change.
* `gradle check` runs TLC, which needs the jar `tla2tools` of `mise.toml`.
* The Stop guard of a reply of [ADR 018](018-a-reply-that-leaves-work-for-later.md) blocks beside this hook with a
  count of its own, so an agent can continue up to twice `stop-blocks` times after a prompt. A subagent can continue
  up to twice `stop-blocks` times as well, because the question about its report and the check of the findings of its
  report each block it at most `stop-blocks` times.
