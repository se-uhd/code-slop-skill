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
(* run, which keeps it. The agent may commit another limit stop-blocks of *)
(* Limits at any time, and the hook reads the limit that the session       *)
(* record holds from the last prompt, MaxBlocks at the start. The model    *)
(* checks that the hook blocks at most that limit times between two        *)
(* prompts of the user, never with a limit of 0, never ends a turn with    *)
(* new findings below the limit of the prompt, and that every attempt to   *)
(* end a turn ends it eventually, whatever the agent does with the         *)
(* findings and the configuration.                                         *)
(***************************************************************************)
EXTENDS Naturals

CONSTANTS
    MaxBlocks,      \* the setting hook.stop-blocks at the start, where 0 turns the blocks off
    Limits,         \* the settings of hook.stop-blocks that a commit of the agent can set
    Fingerprints    \* the fingerprints of the findings; 0 stands for no finding

VARIABLES
    phase,          \* "working", "stopping", or "ended"
    findings,       \* the fingerprint of the findings of the edited tests
    active,         \* stop_hook_active of the next Stop event
    blocks,         \* the count in the state file of the hook
    last,           \* the fingerprint in the state file of the hook
    committed,      \* the setting in HEAD, which a commit of the agent changes
    limit,          \* the setting of the session record, from the last prompt of the user
    chain,          \* the blocks since the last prompt of the user, which the properties read
    early           \* whether the hook ended a turn with new findings below the limit of the record

vars == <<phase, findings, active, blocks, last, committed, limit, chain, early>>

MaxLimit == CHOOSE m \in Limits : \A l \in Limits : l <= m

TypeOK ==
    /\ phase \in {"working", "stopping", "ended"}
    /\ findings \in Fingerprints
    /\ active \in BOOLEAN
    /\ blocks \in 0..MaxLimit
    /\ last \in Fingerprints
    /\ committed \in Limits
    /\ limit \in Limits
    /\ chain \in 0..MaxLimit
    /\ early \in BOOLEAN

Init ==
    /\ phase = "working"
    /\ findings \in Fingerprints
    /\ active = FALSE
    /\ blocks = 0
    /\ last = 0
    /\ committed = MaxBlocks
    /\ limit = MaxBlocks
    /\ chain = 0
    /\ early = FALSE

\* The state that the hook reads: A Stop event without stop_hook_active starts a new count.
count == IF active THEN blocks ELSE 0
previous == IF active THEN last ELSE 0

\* The agent edits the tests, which may change the findings in any way, may commit another limit, and tries to end the
\* turn.
Work ==
    /\ phase = "working"
    /\ findings' \in Fingerprints
    /\ committed' \in Limits
    /\ phase' = "stopping"
    /\ UNCHANGED <<active, blocks, last, limit, chain, early>>

\* The hook ends the turn: without findings, at the limit, or when the findings repeat those of its last block. It
\* keeps its count, so that a run that goes on without the user continues it.
Allow ==
    /\ phase = "stopping"
    /\ \/ findings = 0
       \/ count >= limit
       \/ previous = findings
    /\ phase' = "ended"
    /\ blocks' = count
    /\ last' = previous
    /\ early' = (early \/ (findings # 0 /\ previous # findings /\ count < limit))
    /\ UNCHANGED <<findings, active, committed, limit, chain>>

\* The hook blocks the end of the turn, and the agent works on with stop_hook_active.
Block ==
    /\ phase = "stopping"
    /\ findings # 0
    /\ count < limit
    /\ previous # findings
    /\ blocks' = count + 1
    /\ last' = findings
    /\ chain' = chain + 1
    /\ active' = TRUE
    /\ phase' = "working"
    /\ UNCHANGED <<findings, committed, limit, early>>

\* The user starts a new turn, the client clears stop_hook_active, and the hook records the limit of HEAD.
Prompt ==
    /\ phase = "ended"
    /\ phase' = "working"
    /\ active' = FALSE
    /\ chain' = 0
    /\ limit' = committed
    /\ UNCHANGED <<findings, blocks, last, committed, early>>

\* The run goes on without the user: Another Stop hook blocked, or another extension of pi continues the run.
Continue ==
    /\ phase = "ended"
    /\ phase' = "working"
    /\ active' \in {active, TRUE}
    /\ UNCHANGED <<findings, blocks, last, committed, limit, chain, early>>

Next == Work \/ Allow \/ Block \/ Prompt \/ Continue

Spec == Init /\ [][Next]_vars /\ WF_vars(Work) /\ WF_vars(Allow \/ Block)

\* The hook blocks at most the limit of the record times between two prompts of the user.
BoundedBlocks == chain <= limit

\* A limit that the agent commits in the turn cannot end the turn early: the hook ends a turn with new findings only
\* when its count reached the limit of the record.
NoLoosening == ~early

\* Every attempt to end a turn ends the turn eventually.
TurnsEnd == (phase = "stopping") ~> (phase = "ended")
=============================================================================
