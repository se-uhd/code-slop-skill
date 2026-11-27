------------------------------ MODULE StopHook ------------------------------
(***************************************************************************)
(* The protocol of the Stop hook of code-slop (ADR 003). An agent works,   *)
(* then tries to end the turn. The hook scans the tests that the agent     *)
(* edited and compares the baseline with the start of the turn (ADR 012),  *)
(* and either lets the turn end or blocks it, which makes the agent work   *)
(* on with stop_hook_active set. The hook keeps a count and the            *)
(* fingerprint of the findings of its last block. After the end, the user  *)
(* starts a new turn, which clears stop_hook_active, or the run goes on    *)
(* without the user: Another Stop hook of Claude Code or Codex blocked,    *)
(* which sets stop_hook_active, or another extension of pi continues the   *)
(* run, which keeps it. MaxBlocks is the configuration at the start of the *)
(* turn, which the turn cannot change. The model checks that the hook      *)
(* blocks at most MaxBlocks times between two prompts of the user, never   *)
(* with MaxBlocks = 0, and that every attempt to end a turn ends it        *)
(* eventually, whatever the agent does with the findings.                  *)
(***************************************************************************)
EXTENDS Naturals

CONSTANTS
    MaxBlocks,      \* the setting hook.stop-blocks, where 0 turns the blocks off
    Fingerprints    \* the fingerprints of the findings; 0 stands for no finding

VARIABLES
    phase,          \* "working", "stopping", or "ended"
    findings,       \* the fingerprint of the findings of the edited tests
    active,         \* stop_hook_active of the next Stop event
    blocks,         \* the count in the state file of the hook
    last,           \* the fingerprint in the state file of the hook
    chain           \* the blocks since the last prompt of the user, which the properties read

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

\* The state that the hook reads: A Stop event without stop_hook_active starts a new count.
count == IF active THEN blocks ELSE 0
previous == IF active THEN last ELSE 0

\* The agent edits the tests, which may change the findings in any way, and tries to end the turn.
Work ==
    /\ phase = "working"
    /\ findings' \in Fingerprints
    /\ phase' = "stopping"
    /\ UNCHANGED <<active, blocks, last, chain>>

\* The hook ends the turn: without findings, at the limit, or when the findings repeat those of its last block. It
\* keeps its count, so that a run that goes on without the user continues it.
Allow ==
    /\ phase = "stopping"
    /\ \/ findings = 0
       \/ count >= MaxBlocks
       \/ previous = findings
    /\ phase' = "ended"
    /\ blocks' = count
    /\ last' = previous
    /\ UNCHANGED <<findings, active, chain>>

\* The hook blocks the end of the turn, and the agent works on with stop_hook_active.
Block ==
    /\ phase = "stopping"
    /\ findings # 0
    /\ count < MaxBlocks
    /\ previous # findings
    /\ blocks' = count + 1
    /\ last' = findings
    /\ chain' = chain + 1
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

\* The run goes on without the user: Another Stop hook blocked, or another extension of pi continues the run.
Continue ==
    /\ phase = "ended"
    /\ phase' = "working"
    /\ active' \in {active, TRUE}
    /\ UNCHANGED <<findings, blocks, last, chain>>

Next == Work \/ Allow \/ Block \/ Prompt \/ Continue

Spec == Init /\ [][Next]_vars /\ WF_vars(Work) /\ WF_vars(Allow \/ Block)

\* The hook blocks at most MaxBlocks times between two prompts of the user.
BoundedBlocks == chain <= MaxBlocks /\ blocks <= MaxBlocks

\* Every attempt to end a turn ends the turn eventually.
TurnsEnd == (phase = "stopping") ~> (phase = "ended")
=============================================================================
