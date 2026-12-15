------------------------------ MODULE TextGuard ------------------------------
(***************************************************************************)
(* The protocol of the hook that runs before a tool call that posts a text *)
(* or hands a brief or a report to another agent (docs/design.md,          *)
(* TextGuard.kt). The agent sends a text, in which the writing rules may   *)
(* or may not find problems. The hook lets a text without problems pass.   *)
(* It refuses a text with problems and records its hash, and the agent     *)
(* then sends the same text or another one. The identical text, or any     *)
(* text after MaxBlocks refusals since the last prompt of the user, goes   *)
(* to the user or passes with a note. The agent may also commit a          *)
(* configuration that switches the check off or on, and the hook reads the *)
(* configuration that the session record holds from the last prompt. The   *)
(* model checks that the hook refuses at most MaxBlocks times between two  *)
(* prompts, and never when MaxBlocks = 0. It also checks that the hook     *)
(* never refuses a text twice in a session and never lets a text through   *)
(* unchecked in a turn in which it refused one. Every attempt to send a    *)
(* text has to end with the call running or the user deciding, whatever    *)
(* the agent sends or commits.                                             *)
(***************************************************************************)
EXTENDS Naturals

CONSTANTS
    MaxBlocks,      \* the setting hook.stop-blocks
    Texts           \* the texts that the agent can send

VARIABLES
    bad,            \* the texts with blocking findings
    phase,          \* "writing", "deciding", or "done"
    text,           \* the text that the hook decides on
    refused,        \* the hashes of the refused texts, which the session record keeps for the whole session
    count,          \* the refusals since the last prompt of the user
    committed,      \* whether the configuration in HEAD switches the check on, which the agent can change by a commit
    recorded,       \* whether the configuration that the session record holds from the last prompt switches it on
    ever,           \* the texts that the hook refused in the session, which the properties read
    twice,          \* whether the hook refused a text that it had refused before
    refusedInTurn,  \* whether the hook refused a text since the last prompt
    unchecked       \* whether a text passed without a check after a refusal since the last prompt

vars == <<bad, phase, text, refused, count, committed, recorded, ever, twice, refusedInTurn, unchecked>>

TypeOK ==
    /\ bad \subseteq Texts
    /\ phase \in {"writing", "deciding", "done"}
    /\ text \in Texts
    /\ refused \subseteq Texts
    /\ count \in 0..MaxBlocks
    /\ committed \in BOOLEAN
    /\ recorded \in BOOLEAN
    /\ ever \subseteq Texts
    /\ twice \in BOOLEAN
    /\ refusedInTurn \in BOOLEAN
    /\ unchecked \in BOOLEAN

Init ==
    /\ bad \in SUBSET Texts
    /\ phase = "writing"
    /\ text \in Texts
    /\ refused = {}
    /\ count = 0
    /\ committed \in BOOLEAN
    /\ recorded = committed
    /\ ever = {}
    /\ twice = FALSE
    /\ refusedInTurn = FALSE
    /\ unchecked = FALSE

\* The agent sends a text, any one, also one that the hook refused before.
Send ==
    /\ phase = "writing"
    /\ text' \in Texts
    /\ phase' = "deciding"
    /\ UNCHANGED <<bad, refused, count, committed, recorded, ever, twice, refusedInTurn, unchecked>>

\* The agent commits a configuration that switches the check on or off, or edits the file in the working tree.
Commit ==
    /\ phase = "writing"
    /\ committed' \in BOOLEAN
    /\ UNCHANGED <<bad, phase, text, refused, count, recorded, ever, twice, refusedInTurn, unchecked>>

\* The configuration in the session record switches the check off, so the call runs unchecked.
Skip ==
    /\ phase = "deciding"
    /\ ~recorded
    /\ unchecked' = (unchecked \/ refusedInTurn)
    /\ phase' = "done"
    /\ UNCHANGED <<bad, text, refused, count, committed, recorded, ever, twice, refusedInTurn>>

\* The call runs: a text without problems, the identical text again, or any text at the limit, after the user agreed or
\* with a note.
Pass ==
    /\ phase = "deciding"
    /\ recorded
    /\ \/ text \notin bad
       \/ text \in refused
       \/ count >= MaxBlocks
    /\ phase' = "done"
    /\ UNCHANGED <<bad, text, refused, count, committed, recorded, ever, twice, refusedInTurn, unchecked>>

\* The hook refuses the text, records its hash, and the agent writes again.
Refuse ==
    /\ phase = "deciding"
    /\ recorded
    /\ text \in bad
    /\ text \notin refused
    /\ count < MaxBlocks
    /\ twice' = (twice \/ text \in ever)
    /\ refused' = refused \cup {text}
    /\ ever' = ever \cup {text}
    /\ count' = count + 1
    /\ refusedInTurn' = TRUE
    /\ phase' = "writing"
    /\ UNCHANGED <<bad, text, committed, recorded, unchecked>>

\* The user sends the next prompt, which starts a new count and records the configuration of HEAD. The session record
\* keeps the hashes.
Prompt ==
    /\ phase = "done"
    /\ phase' = "writing"
    /\ count' = 0
    /\ recorded' = committed
    /\ refusedInTurn' = FALSE
    /\ bad' \in SUBSET Texts
    /\ UNCHANGED <<text, refused, committed, ever, twice, unchecked>>

Next == Send \/ Commit \/ Skip \/ Pass \/ Refuse \/ Prompt

Spec == Init /\ [][Next]_vars /\ WF_vars(Send) /\ WF_vars(Skip \/ Pass \/ Refuse)

\* The hook refuses at most MaxBlocks times between two prompts of the user.
BoundedRefusals == count <= MaxBlocks

\* The hook never refuses a text that it refused before in the session.
RefusedOnce == ~twice

\* A configuration that the agent commits after a refusal cannot let a text through unchecked in the same turn.
NoLoosening == ~unchecked

\* Every attempt to send a text ends with the call running or the user deciding.
SendsEnd == (phase = "deciding") ~> (phase = "done")
=============================================================================
