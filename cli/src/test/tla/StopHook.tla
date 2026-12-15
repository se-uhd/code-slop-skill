------------------------------ MODULE StopHook ------------------------------
(***************************************************************************)
(* The protocol of the code-slop Stop hook (ADR 003). An agent works and   *)
(* then tries to end the turn. The hook scans the tests that the agent     *)
(* edited, compares the baseline with the start of the turn (ADR 012), and *)
(* either lets the turn end or blocks it. A block makes the agent continue *)
(* with stop_hook_active set. The hook keeps a count and the fingerprint   *)
(* of the findings at its last block. After the turn ends, either the user *)
(* starts a new turn, which clears stop_hook_active, or the run continues  *)
(* without the user. This happens when another Stop hook of Claude Code or *)
(* Codex blocked, which sets stop_hook_active, or when another pi          *)
(* extension continues the run, which keeps it. At any time, the agent may *)
(* commit another stop-blocks limit from Limits. The hook reads the limit  *)
(* that the session record holds from the last prompt, which is MaxBlocks  *)
(* at the start. The model checks that the hook blocks at most that many   *)
(* times between two prompts of the user, and never with a limit of 0. It  *)
(* also checks that the hook never ends a turn with new findings below the *)
(* limit of the prompt. Every attempt to end a turn has to end it          *)
(* eventually, whatever the agent does with the findings and the           *)
(* configuration. When review records are required (ADR 016), the hook may *)
(* add a note for the user about unpushed commits and pushes without a     *)
(* record to either decision. No action reads the note, so it does not     *)
(* change the state of the guard.                                          *)
(***************************************************************************)
EXTENDS Naturals

CONSTANTS
    MaxBlocks,      \* the setting hook.stop-blocks at the start, where 0 turns the blocks off
    Limits,         \* the settings of hook.stop-blocks that a commit of the agent can set
    Fingerprints    \* the fingerprints of the findings, where 0 stands for no finding

VARIABLES
    phase,          \* "working", "stopping", or "ended"
    findings,       \* the fingerprint of the findings in the edited tests
    active,         \* stop_hook_active of the next Stop event
    blocks,         \* the block count in the state file of the hook
    last,           \* the fingerprint in the state file of the hook
    committed,      \* the setting in HEAD, which the agent can change by a commit
    limit,          \* the setting that the session record holds from the last prompt of the user
    chain,          \* the blocks since the last prompt of the user, which the properties read
    early,          \* whether the hook ended a turn with new findings below the limit of the record
    note            \* whether the last decision of the hook carried the ADR 016 note in systemMessage

vars == <<phase, findings, active, blocks, last, committed, limit, chain, early, note>>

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
    /\ note \in BOOLEAN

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
    /\ note = FALSE

\* The state that the hook reads: A Stop event without stop_hook_active starts a new count.
count == IF active THEN blocks ELSE 0
previous == IF active THEN last ELSE 0

\* The agent edits the tests, which can change the findings in any way. It may commit another limit, and it tries to
\* end the turn.
Work ==
    /\ phase = "working"
    /\ findings' \in Fingerprints
    /\ committed' \in Limits
    /\ phase' = "stopping"
    /\ UNCHANGED <<active, blocks, last, limit, chain, early, note>>

\* The hook ends the turn: without findings, at the limit, or when the findings repeat those of its last block. It
\* keeps its count, so that a run that goes on without the user continues it. It may add the note of ADR 016.
Allow ==
    /\ phase = "stopping"
    /\ \/ findings = 0
       \/ count >= limit
       \/ previous = findings
    /\ phase' = "ended"
    /\ blocks' = count
    /\ last' = previous
    /\ early' = (early \/ (findings # 0 /\ previous # findings /\ count < limit))
    /\ note' \in BOOLEAN
    /\ UNCHANGED <<findings, active, committed, limit, chain>>

\* The hook blocks the end of the turn, and the agent works on with stop_hook_active. The note of ADR 016 may come with
\* the block, outside its reason.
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
    /\ note' \in BOOLEAN
    /\ UNCHANGED <<findings, committed, limit, early>>

\* The user starts a new turn, the client clears stop_hook_active, and the hook records the limit of HEAD.
Prompt ==
    /\ phase = "ended"
    /\ phase' = "working"
    /\ active' = FALSE
    /\ chain' = 0
    /\ limit' = committed
    /\ UNCHANGED <<findings, blocks, last, committed, early, note>>

\* The run goes on without the user: Another Stop hook blocked, or another extension of pi continues the run.
Continue ==
    /\ phase = "ended"
    /\ phase' = "working"
    /\ active' \in {active, TRUE}
    /\ UNCHANGED <<findings, blocks, last, committed, limit, chain, early, note>>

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
