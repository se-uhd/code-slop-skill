# Does the hook block a reply that leaves work for later?

## Decision Metadata

### Status

Accepted

### Date

2026-12-07

### Involved

* Sebastian Baltes (decision)
* Claude Code (measurement and implementation)

## Context

The user follows the principle "Don't defer, do": an agent does the work that it finds in the scope of its task now.
Agents still ended turns with a list such as `Left for later:` or a sentence such as
`I'll fix that in a later version` for work that they could do. An instruction in the memory of the agent did not stop
the habit. A reply or a report keeps a step for later only for one of these reasons, and it names the reason:

1. The step needs a decision or an action that only the user can make or do, such as a password.
2. A rule of the user or of the repository forbids the step now, such as a push without the word of the user.
3. The step needs an input that does not exist yet, such as the result of a CI run.

Until now, the hooks of the texts never blocked a reply ([design.md](../design.md#hooks-of-the-texts)). The user has
already read a reply when the turn ends, so a new wording of the same text gives the user nothing.

## Considered Options

* A note at the next prompt, as for the other findings of `[session] replies`.
* An instruction in `AGENTS.md` and in the skills.
* A block of the end of the turn through a Stop guard of its own, with the limit `stop-blocks` of
  [ADR 003](003-stop-hook-without-a-loop.md).

## Decision(s)

The third option. The fix of this finding is the work, not a new wording, so the agent does the work before the user
acts on the reply. A note comes too late, and an instruction did not change the habit.

* The rule `no-deferred-work` of `rules/writing.toml` applies to the kinds `report` and `reply`. Its detector
  `deferrals` finds each passage that names a later time or open work, and the hooks ask the agent whether the passage
  leaves work of its task for later ([ADR 019](019-a-question-about-work-for-later.md)), because word patterns cannot
  decide it. [measurements.md](../measurements.md#work-for-later) gives the measurement.
* `[session] deferred-work = true` of `code-slop.toml` switches the rule on, and it is off in a repository that does
  not set it. The key works alone: `[session] reports` and `replies` keep the other rules of these kinds off.
* A reply: at `Stop`, the hook with `--session` checks the last reply, and a Stop guard of its own with the state
  `stop-<session>-reply` blocks the end of the turn with the question of ADR 019, under the limits of ADR 003. At the
  limit, the turn ends, and the user gets the passages that the guard did not ask about as `systemMessage`. No other
  rule blocks a reply.
* A report: the same question goes to the subagent through the Stop guard of `SubagentStop` of each subagent in Codex
  and through a refusal before `SubagentHandback` in Claude Code, also where `reports` is off.
* The pi extension continues a run also on a block of the launcher with `--session` at the end of the run. It
  forgets the last reply on input of the user, so that the guard never blocks a new turn with the reply of an earlier
  one.

## Consequences

* An agent ends a turn after it does the work, names the reason, or answers that no quoted passage leaves work, and
  the user sees what remains.
* The reply guard and the Stop guard of the hooks of the repository keep their own states. Claude Code and Codex set
  `stop_hook_active` after the block of either, so for one guard a block of the other is a run that goes on without a
  prompt, which `StopHook.tla` models with its action `Continue`. The protocol of the guard does not change, and each
  guard blocks at most `stop-blocks` times after a prompt, so the agent continues at most twice as often. A subagent
  also continues at most twice `stop-blocks` times, because the question about its report blocks it at most
  `stop-blocks` times beside the guard or the refusals of `[session] reports`. This amends the limit of
  [ADR 003](003-stop-hook-without-a-loop.md).
* A text that leaves work for later without a form of the rule gets no question, and the review skills judge it.
