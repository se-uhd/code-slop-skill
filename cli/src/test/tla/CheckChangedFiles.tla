-------------------------- MODULE CheckChangedFiles --------------------------
(***************************************************************************)
(* The protocol of `code-slop check-changed-files` at the end of a turn    *)
(* (ADR 003). An agent works and then tries to end the turn. The command   *)
(* checks the changed files and either blocks the end of the turn or lets  *)
(* it end. A block makes the agent work on. A key stands for the worktree, *)
(* the path, the kind, and the message of a finding, and the command       *)
(* counts the findings of each key. The state of the session holds the     *)
(* counts of the last block, or none after a call that let the turn end.   *)
(* The command blocks when the state holds no block and the files have     *)
(* findings, and again only when no count is higher than at the last block *)
(* and at least one count is lower. The agent can change the counts in any *)
(* way while it works. The model checks that every attempt to end a turn   *)
(* ends the turn eventually, that the blocks in a row are at most as many  *)
(* as the findings of the first of them, and that the command lets a turn  *)
(* with findings end only after a block. The model leaves out the findings *)
(* in files that did not change in the session, which never block (ADR     *)
(* 016).                                                                   *)
(***************************************************************************)
EXTENDS Naturals, FiniteSets

CONSTANTS
    Keys,           \* the keys of the findings that the files changed in the session can have
    Max             \* the highest count of the findings of one key

VARIABLES
    phase,          \* "working", "stopping", or "ended"
    found,          \* the count of the findings of each key in the files changed in the session
    blocked,        \* whether the state of the session holds a block, which a call that lets the turn end deletes
    last,           \* the counts of the last block
    chain,          \* the blocks since the last call that let a turn end, which the properties read
    first           \* the number of findings of the first block of the chain, which the properties read

vars == <<phase, found, blocked, last, chain, first>>

Counts == [Keys -> 0..Max]

None == [key \in Keys |-> 0]

\* The number of findings of all keys, as the number of pairs of a key and a number up to its count.
Total(counts) == Cardinality({pair \in Keys \X (1..Max) : pair[2] <= counts[pair[1]]})

TypeOK ==
    /\ phase \in {"working", "stopping", "ended"}
    /\ found \in Counts
    /\ blocked \in BOOLEAN
    /\ last \in Counts
    /\ chain \in 0..(Cardinality(Keys) * Max)
    /\ first \in 0..(Cardinality(Keys) * Max)

Init ==
    /\ phase = "working"
    /\ found \in Counts
    /\ blocked = FALSE
    /\ last = None
    /\ chain = 0
    /\ first = 0

\* The agent edits the files, which can change the counts in any way, and it tries to end the turn.
Work ==
    /\ phase = "working"
    /\ found' \in Counts
    /\ phase' = "stopping"
    /\ UNCHANGED <<blocked, last, chain, first>>

\* Whether no count is higher than at the last block and at least one count is lower.
Fewer == (\A key \in Keys : found[key] <= last[key]) /\ (\E key \in Keys : found[key] < last[key])

\* Whether the command blocks: a first block for any finding, and a later block only for fewer findings.
Blocks == found # None /\ (~blocked \/ Fewer)

\* The command blocks the end of the turn, keeps the counts of the block, and the agent works on.
Block ==
    /\ phase = "stopping"
    /\ Blocks
    /\ blocked' = TRUE
    /\ last' = found
    /\ chain' = chain + 1
    /\ first' = IF blocked THEN first ELSE Total(found)
    /\ phase' = "working"
    /\ UNCHANGED found

\* The command lets the turn end and deletes the state, so that the first call of the next turn can block again.
Allow ==
    /\ phase = "stopping"
    /\ ~Blocks
    /\ blocked' = FALSE
    /\ last' = None
    /\ chain' = 0
    /\ first' = 0
    /\ phase' = "ended"
    /\ UNCHANGED found

\* The user starts a new turn.
Prompt ==
    /\ phase = "ended"
    /\ phase' = "working"
    /\ UNCHANGED <<found, blocked, last, chain, first>>

Next == Work \/ Block \/ Allow \/ Prompt

Spec == Init /\ [][Next]_vars /\ WF_vars(Work) /\ WF_vars(Block \/ Allow)

\* The blocks in a row are at most as many as the findings of the first of them.
BoundedBlocks == chain <= first

\* A turn with findings ends only after a block in the same chain.
NoEndWithoutBlock == [][(phase = "stopping" /\ phase' = "ended" /\ found # None) => blocked]_vars

\* Every attempt to end a turn ends the turn eventually.
TurnsEnd == (phase = "stopping") ~> (phase = "ended")
=============================================================================
