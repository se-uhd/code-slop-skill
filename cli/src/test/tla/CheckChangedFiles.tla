-------------------------- MODULE CheckChangedFiles --------------------------
(***************************************************************************)
(* The protocol of `code-slop check-changed-files` at the end of a turn    *)
(* (ADR 003). An agent works and then tries to end the turn. The command   *)
(* checks the changed files and either blocks the end of the turn or lets  *)
(* it end. A block makes the agent work on. The state of the session holds *)
(* the findings of the last block, or none after a call that let the turn  *)
(* end. The command blocks when the state holds no block and the files     *)
(* have findings, and again only when the findings are a strict subset of  *)
(* those of the last block. The agent can change the findings in any way   *)
(* while it works. The model checks that every attempt to end a turn ends  *)
(* the turn eventually, that the blocks in a row are at most as many as    *)
(* the findings of the first of them, and that the command lets a turn     *)
(* with findings end only after a block.                                   *)
(***************************************************************************)
EXTENDS Naturals, FiniteSets

CONSTANTS
    Issues          \* the findings that the changed files can have

VARIABLES
    phase,          \* "working", "stopping", or "ended"
    found,          \* the findings in the changed files
    blocked,        \* whether the state of the session holds a block, which a call that lets the turn end deletes
    last,           \* the findings of the last block
    chain,          \* the blocks since the last call that let a turn end, which the properties read
    first           \* the number of findings of the first block of the chain, which the properties read

vars == <<phase, found, blocked, last, chain, first>>

TypeOK ==
    /\ phase \in {"working", "stopping", "ended"}
    /\ found \subseteq Issues
    /\ blocked \in BOOLEAN
    /\ last \subseteq Issues
    /\ chain \in 0..Cardinality(Issues)
    /\ first \in 0..Cardinality(Issues)

Init ==
    /\ phase = "working"
    /\ found \in SUBSET Issues
    /\ blocked = FALSE
    /\ last = {}
    /\ chain = 0
    /\ first = 0

\* The agent edits the files, which can change the findings in any way, and it tries to end the turn.
Work ==
    /\ phase = "working"
    /\ found' \in SUBSET Issues
    /\ phase' = "stopping"
    /\ UNCHANGED <<blocked, last, chain, first>>

\* Whether the command blocks: a first block for any finding, and a later block for a strict subset of the last one.
Blocks == found # {} /\ (~blocked \/ (found \subseteq last /\ found # last))

\* The command blocks the end of the turn, keeps the findings of the block, and the agent works on.
Block ==
    /\ phase = "stopping"
    /\ Blocks
    /\ blocked' = TRUE
    /\ last' = found
    /\ chain' = chain + 1
    /\ first' = IF blocked THEN first ELSE Cardinality(found)
    /\ phase' = "working"
    /\ UNCHANGED found

\* The command lets the turn end and deletes the state, so that the first call of the next turn can block again.
Allow ==
    /\ phase = "stopping"
    /\ ~Blocks
    /\ blocked' = FALSE
    /\ last' = {}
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
NoEndWithoutBlock == [][(phase = "stopping" /\ phase' = "ended" /\ found # {}) => blocked]_vars

\* Every attempt to end a turn ends the turn eventually.
TurnsEnd == (phase = "stopping") ~> (phase = "ended")
=============================================================================
