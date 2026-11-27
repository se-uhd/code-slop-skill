------------------------------ MODULE TextGuard ------------------------------
(***************************************************************************)
(* The protocol of the hook before a tool call that posts a text or hands *)
(* a brief or a report to another agent (docs/design.md, TextGuard.kt).   *)
(* The agent sends a text, which the writing rules find problems in or    *)
(* not. The hook lets a text without problems through, refuses a text     *)
(* with problems, and records its hash, and the agent then sends a text   *)
(* again, the same or another one. The identical text, or any text after  *)
(* MaxBlocks refusals since the last prompt of the user, goes to the user *)
(* or passes with a note. The model checks that the hook refuses at most  *)
(* MaxBlocks times between two prompts, never with MaxBlocks = 0, never   *)
(* refuses a text twice, and that every attempt to send a text ends with  *)
(* the call running or the user deciding, whatever the agent sends.       *)
(***************************************************************************)
EXTENDS Naturals

CONSTANTS
    MaxBlocks,      \* the setting hook.stop-blocks
    Texts           \* the texts that the agent can send

VARIABLES
    bad,            \* the texts with blocking findings
    phase,          \* "writing", "deciding", or "done"
    text,           \* the text that the hook decides on
    refused,        \* the hashes of the refused texts in the session record
    count,          \* the refusals since the last prompt of the user
    twice           \* whether the hook refused a text that it had refused before

vars == <<bad, phase, text, refused, count, twice>>

TypeOK ==
    /\ bad \subseteq Texts
    /\ phase \in {"writing", "deciding", "done"}
    /\ text \in Texts
    /\ refused \subseteq Texts
    /\ count \in 0..MaxBlocks
    /\ twice \in BOOLEAN

Init ==
    /\ bad \in SUBSET Texts
    /\ phase = "writing"
    /\ text \in Texts
    /\ refused = {}
    /\ count = 0
    /\ twice = FALSE

\* The agent sends a text, any one, also one that the hook refused before.
Send ==
    /\ phase = "writing"
    /\ text' \in Texts
    /\ phase' = "deciding"
    /\ UNCHANGED <<bad, refused, count, twice>>

\* The call runs: a text without problems, the identical text again, or any text at the limit, after the user agreed or
\* with a note.
Pass ==
    /\ phase = "deciding"
    /\ \/ text \notin bad
       \/ text \in refused
       \/ count >= MaxBlocks
    /\ phase' = "done"
    /\ UNCHANGED <<bad, text, refused, count, twice>>

\* The hook refuses the text, records its hash, and the agent writes again.
Refuse ==
    /\ phase = "deciding"
    /\ text \in bad
    /\ text \notin refused
    /\ count < MaxBlocks
    /\ twice' = (twice \/ text \in refused)
    /\ refused' = refused \cup {text}
    /\ count' = count + 1
    /\ phase' = "writing"
    /\ UNCHANGED <<bad, text>>

\* The user sends the next prompt, which starts a new count. The session record keeps the hashes.
Prompt ==
    /\ phase = "done"
    /\ phase' = "writing"
    /\ count' = 0
    /\ bad' \in SUBSET Texts
    /\ UNCHANGED <<text, refused, twice>>

Next == Send \/ Pass \/ Refuse \/ Prompt

Spec == Init /\ [][Next]_vars /\ WF_vars(Send) /\ WF_vars(Pass \/ Refuse)

\* The hook refuses at most MaxBlocks times between two prompts of the user.
BoundedRefusals == count <= MaxBlocks

\* The hook never refuses a text that it refused before.
RefusedOnce == ~twice

\* Every attempt to send a text ends with the call running or the user deciding.
SendsEnd == (phase = "deciding") ~> (phase = "done")
=============================================================================
