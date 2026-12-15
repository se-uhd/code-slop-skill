# Which test files does the Stop hook scan at the end of a turn?

## Decision Metadata

### Status

Accepted

### Date

2026-11-27

### Involved

* Sebastian Baltes (decision)
* Claude Code (analysis and implementation)

## Context

The Stop hook scanned every test file in the working tree that differed from HEAD or that Git did not track. That set
included files that the agent did not write, such as the half-written test of a student who asks the agent a question.
It also included the files of another session in the same checkout, which the agent then rewrote while that session
worked on them. It missed a test that the agent wrote and committed in the same turn, because the file no longer
differed from HEAD.

A finding in a file that the agent did not touch must never block a student of Coffee Kitty (K1). A finding in a file
that the agent touched should block the agent, committed or not.

## Considered Options

* The test files that differ from HEAD or are untracked, as before, which includes files of others and misses a
  committed test.
* The test files that changed between the start and the end of the turn, compared with a snapshot of the working tree
  that a `UserPromptSubmit` hook takes. This set also counts what the user or another session changes during the turn.
* The test files that the edit tools of the session changed since the hook last let a turn end.

## Decision(s)

The third option, because it names only files that the agent changed, and the hook can distinguish them from the files
of the user and of other sessions.

* The touched files of a session are the files that its edit tools changed since the Stop hook last let a turn of the
  session end: `Edit`, `Write`, and `MultiEdit` of Claude Code, `apply_patch` of Codex, and `edit` and `write` of pi.
* The hook that runs after a tool call records the absolute path of each edited file in
  `<common-dir>/code-slop/session-<id>.json`, under a lock, so that the hooks of parallel tool calls do not lose a path.
  All worktrees of a repository share the common Git directory.
* At the end of a turn, the hook scans each touched file, committed or not, that still exists, belongs to a worktree of
  the project, is a test file under the configuration of its worktree, and is not ignored by Git.
* When the Stop guard lets the turn end, the hook deletes the record of the touched files. When the guard blocks, the
  record stays, and the edits of the continued turn add to it. At the start of a turn, the hook deletes the records and
  the Stop guard states that have not changed for 30 days.
* The `cwd` of the Stop event determines only the worktree whose configuration the hook reads and whose common Git
  directory holds the state. When `cwd` is outside the project, the hook uses the project at `--root`.

## Consequences

* A turn that does not edit a test file always ends, whatever the working tree holds. Changes by the user and by other
  sessions never block a turn.
* A test that the agent edits and commits in the same turn still blocks the end of the turn.
* A test that the agent writes through the shell, such as with `cat >` or `sed -i`, is not a touched file. The commit
  check reports it when the agent commits it, and the full scan in CI reports it in any case.
* An edit of a file with an extension that the launcher skips is not recorded, so the launcher has to pass every file
  type that a check reads.
* The pi extension passes the session ID with each event, as Claude Code and Codex do.
