# Does the hook ask the agent about a passage that names work for later?

## Decision Metadata

### Status

Accepted

### Date

2026-12-07

### Involved

* Sebastian Baltes (decision)
* Claude Code (measurement and implementation)

## Context

[ADR 018](018-a-reply-that-leaves-work-for-later.md) blocks a reply or a report that leaves work for later without a
reason. [ADR 014](014-writing-rules-from-ai-slop.md) does not allow a false finding of a deterministic rule, so the
first detector of `no-deferred-work` reported only the forms that it could be sure of. Three adversarial reviews showed
that a detector with word patterns cannot decide whether a sentence leaves work of the agent for later. A plan that the
user asked for, a lecture, the history of pull requests, and a step that is done use the same words as a deferral. After
the reviews, the detector read only a few labels and sentences in the first person. It found 1 deferral in 8,423 texts
and still blocked correct replies, such as a plan in the first person. The user called this result useless.

## Considered Options

* A deterministic rule without false findings, as ADR 014 requires, which is the state before this record.
* A heuristic rule, whose candidates only the review skills judge, after the turn.
* A question: The detector finds each passage that names a later time or open work, and the hook asks the agent about
  it. The agent then does the work, names the reason, or answers in one line that the passage does not leave work.

## Decision(s)

The third option. The agent wrote the text and knows its task, so it can judge in one line what a detector with word
patterns cannot.

* `DeferralsDetector` finds each sentence with a form from the `patterns` of the rule, such as `in a later PR`,
  `for now`, `follow-up`, `Next steps`, `remaining`, `TODO`, or `I did not check`, and each item under a label with
  such a form. No finding comes from a quotation, code, a form in italics, the text of an alert, reported speech and the
  text that a line of reported speech introduces, or a checked, struck, or done item. Nor does a sentence that answers
  the question in the words of `negations`, such as `No passage leaves work of my task`. Another negation, as in
  `No test fails, and I'll fix the docs in a later PR`, gives a finding. The message of a finding quotes the passage.
* The reply guard blocks with a question, not with an accusation. In its message, the guard names the passages, as in
  `code-slop: you name a later time or open work in these passages of your reply (2):`, quotes each of them, and asks:
  "If one of these passages leaves work of your task for later, do this work now, or name the reason: a decision or an
  action that only the user can make or do, a rule that forbids the step now, or an input that does not exist yet. If
  no passage leaves work of your task, say so in one line, and end the turn." It also names the exemption comment
  `<!-- code-slop: allow no-deferred-work <reason> -->`.
* The guard keeps a fingerprint of each quoted passage until the next prompt. It blocks again only for a passage that no
  earlier block quoted, and at most `stop-blocks` times after a prompt. In the answer to a block, it skips each sentence
  and each item that names a reason in the words of the `reasons` of the rule, such as `needs your decision`,
  `needs your word`, or `waits for`, because the guard asks for such a reason in the question. Before the first block,
  such a sentence still gets the question, because a text can hold a reason for one step and leave another step for
  later. An answer without a form, an answer that names a reason, and a reply that repeats a quoted passage end the
  turn.
* A report gets the same question through the Stop guard at the `SubagentStop` of each subagent, with the state
  `stop-<session>-<agent>-report`, and in Claude Code through a refusal before `SubagentHandback`. For a report, the
  question ends with "say so in one line at the end of the report. With each of these answers, give the whole report
  again, since your last message is the report." The refusal count lasts for the life of the subagent, because no user
  prompt comes between the refusals. `TextGuard` lets a report through with a note when the lines of its blocking
  findings have not changed since a refusal, so a report that only adds the answer is not refused again.
* The guard never asks the agent to reword the text. The exemption comment still exempts a passage, and the question
  holds the comment, but an answer does not need one.

ADR 014 does not apply to this question. A finding of a deterministic rule fails a check or refuses a text until the
writer changes it. A false finding there makes the writer rewrite a correct text or add an exemption comment that a
reader has to judge later, so ADR 014 allows none. With a question, the guard does not ask for a change: The detector
finds a form in the text, and the agent, which knows its task, decides whether the passage leaves work. A false
candidate costs one short extra round, in which the agent answers in one line, and the guard does not quote that passage
again.

## Consequences

* In the corpus of [measurements.md](../measurements.md#work-for-later), 14.3% of the replies and 7.4% of the reports
  get the question, below the limit of 15% that the user set for the extra rounds. In a random sample of 50 texts with
  a question, 5 leave work of the agent for later without a reason. In a sample of 50 texts without a question, 1 does,
  and the review skills judge such texts.
* A new form in `patterns` raises the share of texts with a question, so a change of the forms repeats the measurement.
* Each block of the question quotes at least one new passage and counts toward `stop-blocks`, so the limit of
  [ADR 003](003-stop-hook-without-a-loop.md) holds. `StopHook.tla` checks the guard in general, whose next block needs
  findings that differ from the last ones, and a new passage is a stricter condition.
* At the limit, the turn ends or the report goes back, and the user gets the passages that the guard did not ask about
  as `systemMessage`, with the words "the reply of the agent" or "a subagent handed back its report".
