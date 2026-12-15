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

The hook that runs after an edit returns the findings in a test file to the agent, but the agent can ignore them and
end the turn. A Stop hook can refuse to end the turn while the tests that the agent edited still have findings. Claude
Code and Codex then continue the agent and set `stop_hook_active` in the next Stop event, after every block. pi has no
such field, and its extension continues a run with `agent_before_settle`. A hook that blocks as long as findings remain
keeps an agent running forever when the agent cannot or will not fix a finding.

## Considered Options

* Block only without `stop_hook_active`, so at most once per turn.
* Block as long as findings remain, without a limit.
* Block while the findings change, at most a fixed number of times after each user prompt.

## Decision(s)

The third option, because an agent that fixes findings one by one gets the next ones, and an agent that makes no
progress stops.

* Without `stop_hook_active`, a turn starts a new count, and the hook blocks once.
* With `stop_hook_active`, the hook blocks again only when the findings differ from those of its previous block.
* The hook blocks at most `stop-blocks` times (default 3) after each user prompt. Then it lets the turn end and shows
  the remaining findings to the user as `systemMessage`. With 0 or less, the hook never blocks and only shows them.
* The hook keeps the count and a hash of the findings per session in `<common-dir>/code-slop/stop-<session>`, which all
  worktrees of a repository share. [ADR 010](010-files-that-a-turn-touched.md) defines which test files it scans.
* When the hook lets a turn end with `stop_hook_active`, it keeps the count, because the run can continue without a
  prompt: Another Stop hook of Claude Code or Codex blocks, or another pi extension continues the run.
* The pi extension sets `stop_hook_active` after its own block. It clears the field on user input (the sources
  `interactive` and `rpc`), but not on input from another extension and not when the hook lets the run end.
* The TLA+ model `cli/src/test/tla/StopHook.tla` checks with TLC, for `stop-blocks` of 0, 1, and 3, that at most
  `stop-blocks` blocks follow a user prompt, also when the run continues without a prompt. It also checks that every
  attempt to end a turn ends it, whatever the agent does with the findings. Without the two limits, TLC finds a behavior
  in which the turn never ends. With a count that restarts after an allowed end, it finds a behavior with more blocks
  than the limit.

## Consequences

* An agent gets up to three chances to fix the tests of a turn, and the user sees what remains.
* A finding that the agent cannot fix ends the turn after one block, because the findings do not change.
* `gradle check` runs TLC, which needs the `tla2tools` jar that `mise.toml` pins.
* The reply guard of [ADR 018](018-a-reply-that-leaves-work-for-later.md) blocks alongside this hook with its own
  count, so an agent can continue up to twice `stop-blocks` times after a prompt. A subagent can also continue up to
  twice `stop-blocks` times, because the question about its report and the check of the findings in its report each
  block it at most `stop-blocks` times.
