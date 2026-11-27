# How does the Stop hook block the end of a turn without keeping the agent running forever?

## Decision Metadata

### Status

Accepted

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
* Block while the findings change, at most a fixed number of times in a row.

## Decision(s)

The third option, because an agent that fixes findings one by one gets the next ones, and an agent that makes no
progress stops.

* Without `stop_hook_active`, a turn starts a new count, and the hook blocks once.
* With `stop_hook_active`, the hook blocks again only when the findings differ from those of its previous block.
* At most `stop-blocks` blocks (default 3) follow each other. Then the hook lets the turn end and shows the remaining
  findings to the user as `systemMessage`.
* The hook keeps the count and a hash of the findings per session in `<common-dir>/code-slop/stop-<session>`, which all
  worktrees of a repository share. [ADR 010](010-files-that-a-turn-touched.md) defines which test files it scans.
* The pi extension sets `stop_hook_active` after its own block and clears it on input of the user.
* The model `cli/src/test/tla/StopHook.tla` checks with TLC that at most `stop-blocks` blocks follow each other and that
  every attempt to end a turn ends it, whatever the agent does with the findings. Without the two limits, TLC finds a
  behavior in which the turn never ends.

## Consequences

* An agent gets up to three chances to fix the tests of a turn, and the user sees what remains.
* A finding that the agent cannot fix ends the turn after one block, because the findings do not change.
* `gradle check` runs TLC, which needs the jar `tla2tools` of `mise.toml`.
