------------------------------ MODULE StopHook ------------------------------
(***************************************************************************)
(* The protocol of the Stop hook of code-slop (ADR 003). An agent works,   *)
(* then tries to end the turn. The hook scans the changed tests and either *)
(* lets the turn end or blocks it, which makes the agent work on with      *)
(* stop_hook_active set. The hook keeps a count and the fingerprint of the *)
(* findings of its last block. The user starts a new turn after the end.   *)
(* The model checks that the hook blocks at most MaxBlocks times in a row  *)
(* and that every attempt to end a turn ends it eventually, whatever the   *)
(* agent does with the findings.                                           *)
(***************************************************************************)
EXTENDS Naturals

CONSTANTS
    MaxBlocks,      \* the setting hook.stop-blocks
    Fingerprints    \* the fingerprints of the findings; 0 stands for no finding

VARIABLES
    phase,          \* "working", "stopping", or "ended"
    findings,       \* the fingerprint of the findings of the changed tests
    active,         \* stop_hook_active of the next Stop event
    blocks,         \* the count in the state file of the hook
    last,           \* the fingerprint in the state file of the hook
    chain           \* the blocks in a row in this turn, which the properties read

vars == <<phase, findings, active, blocks, last, chain>>

TypeOK ==
    /\ phase \in {"working", "stopping", "ended"}
    /\ findings \in Fingerprints
    /\ active \in BOOLEAN
    /\ blocks \in 0..MaxBlocks
    /\ last \in Fingerprints
    /\ chain \in 0..MaxBlocks

Init ==
    /\ phase = "working"
    /\ findings \in Fingerprints
    /\ active = FALSE
    /\ blocks = 0
    /\ last = 0
    /\ chain = 0

\* The agent edits the tests, which may change the findings in any way, and tries to end the turn.
Work ==
    /\ phase = "working"
    /\ findings' \in Fingerprints
    /\ phase' = "stopping"
    /\ UNCHANGED <<active, blocks, last, chain>>

\* The hook ends the turn: without findings, or when a block in a row repeats the last one or reaches the limit.
Allow ==
    /\ phase = "stopping"
    /\ \/ findings = 0
       \/ active /\ (blocks >= MaxBlocks \/ last = findings)
    /\ phase' = "ended"
    /\ blocks' = 0
    /\ last' = 0
    /\ UNCHANGED <<findings, active, chain>>

\* The hook blocks the end of the turn. Without stop_hook_active, the count starts again.
Block ==
    /\ phase = "stopping"
    /\ findings # 0
    /\ \/ ~active
       \/ blocks < MaxBlocks /\ last # findings
    /\ blocks' = IF active THEN blocks + 1 ELSE 1
    /\ last' = findings
    /\ chain' = IF active THEN chain + 1 ELSE 1
    /\ active' = TRUE
    /\ phase' = "working"
    /\ UNCHANGED findings

\* The user starts a new turn, and the client clears stop_hook_active.
Prompt ==
    /\ phase = "ended"
    /\ phase' = "working"
    /\ active' = FALSE
    /\ chain' = 0
    /\ UNCHANGED <<findings, blocks, last>>

Next == Work \/ Allow \/ Block \/ Prompt

Spec == Init /\ [][Next]_vars /\ WF_vars(Work) /\ WF_vars(Allow \/ Block)

\* The hook blocks at most MaxBlocks times in a row.
BoundedBlocks == chain <= MaxBlocks /\ blocks <= MaxBlocks

\* Every attempt to end a turn ends the turn eventually.
TurnsEnd == (phase = "stopping") ~> (phase = "ended")
=============================================================================
