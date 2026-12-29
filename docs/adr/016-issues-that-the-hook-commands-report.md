# Which findings do `check-files` and `check-changed-files` report?

## Decision Metadata

### Status

Accepted

### Date

2026-12-27

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

The hook configuration of a repository runs `check-files` after each edit and `check-changed-files` when the agent tries
to end a turn ([ADR 017](017-commands-without-knowledge-of-the-clients.md)). A command that exits with 1 blocks the call
and gives the agent its findings. `check-files` runs `check-markdown`, `check-comments`, or `scan-tests` on a file, and
it compares the baseline with HEAD after a change of the baseline or of a configuration file. Each of these checks reads
a whole file, so a check after an edit also reports the findings on the lines that the edit left alone. On 2026-12-17,
the transcripts of Claude Code in four repositories of the maintainer, from 2026-11-26 to 2026-12-17, held 759 blocks
after an edit with 969 findings at 374 places, because each block repeated every finding of the edited file.

The end of a turn raises another question: which files belong to the work of the agent. A working tree can hold a
half-written test of the user, or a file that another session in the same checkout edits. No command reads the events
of an agentic coding tool (ADR 017), so no command gets the name of the tool that changed a file.

## Considered Options

* Report every finding of each file that the session changed, after each edit and at the end of a turn, with the paths
  recorded from the edit events of the session.
* Report every finding of each changed file, after each edit and at the end of a turn.
* After an edit, report only the findings on the lines that differ from HEAD, and a finding without a line once per
  session. At the end of a turn and at a commit, report the findings on every line, and block the end of a turn for each
  changed file.
* Report the same findings, but block the end of a turn only for the files that changed after the start of the session,
  at which a command records a hash of each changed file.

## Decision(s)

The fourth option. After an edit, an agent gets the findings on the lines that differ from HEAD, and each later edit of
the file repeats them. Without `[hook] stop-texts`, no command checks a Markdown file or a comment at the end of a turn
or at a commit, so the repetition is the only reminder of a finding there. A finding without a line can be older than
the edit, so a session gets it only once. The first option misses a file that the agent writes through the shell. The
second option repeats the findings of a file at each edit. The third option blocks the agent for a file that it did not
change and may then start to fix.

* `check-files <path>...` keeps the findings on the lines that `git diff -U0 HEAD` shows as added, and on every line of
  a file that HEAD lacks. The diff reads the file as text, without a text conversion, whatever attribute marks it. A
  line that an earlier edit of the turn changed counts again. Each worktree uses the configuration of its HEAD.
* With `--session <id>`, `check-files` reports a finding without a line once per session, such as a finding of the
  structure of an ADR. The session state keeps the hash of the path and the message of each such finding (`reported`).
* `check-files` turns a failure of the test scan, and `check-changed-files` a failure of any check, into a finding of
  its file, which then blocks as well.
* `check-files` also checks a file that Git ignores, as the maintainer decided on 2026-12-27. A skip hides a finding in
  such a file without a message, and a note in place of the check would appear after most edits: Of the 296 files that
  agents had edited in the main worktree of code-slop until then, Git ignored 277. In a copy of the 274 that still
  existed, no file had a finding with the settings of code-slop, and 9 files had one with every comment rule turned on.
* The commands for the hooks do not print the notes of `check-markdown` and `check-comments`, such as that on a missing
  ADR template. The state that such a note describes lasts, so the note would appear after each edit of a record.
* A finding in a file that the call did not name stays, such as a finding of the comparison of the baseline with HEAD
  ([ADR 008](008-baseline-counts-that-only-fall.md)).
* `check-changed-files` checks every line of each file that differs from HEAD and of each untracked file that Git does
  not ignore, with the configuration of HEAD. A change can cause a finding on a line that it leaves alone, such as the
  bullets below a deleted heading of a changelog, and `check-files` does not report it. `scan-tests`, `check-markdown`,
  and `check-comments` also read every line, so a repository that passes them holds no older finding there outside its
  baseline. The command scans the test files and the support files among them, looks for losses in them and in the
  deleted files ([ADR 034](034-losses-over-all-changed-tests.md)), and compares the baseline with that of HEAD
  (ADR 008). With `[hook] stop-texts`, it also runs `check-markdown` and `check-comments` on these files.
* `record-changed-files --session <id>` runs at the start of a session, because the agent has already changed files when
  its first turn ends. For each worktree, it keeps the SHA-256 of each changed file and a mark for each deleted one
  (`start`), and Git stores the content of those that the comparison reads. The first record stays, since a later one
  would hold changes of the agent.
* `check-changed-files` blocks the end of a turn, by the rule of [ADR 003](003-end-of-a-turn-without-a-loop.md), only
  for a finding in a file that changed in the session. Such a file differs from its state in the record, or from HEAD
  when the record does not name it, also when Git does not list it. A folder counts when a file in it does. The command
  lists the other findings last, below `issues-outside-the-session`, without advice on them.
* In a worktree without a record, every file counts as changed, so that a missing record lets no finding pass.

## Consequences

* An agent can get a finding in an ignored file, which no check of the whole repository reports.
* A half-written test from before the session does not block the end of a turn. No command can tell who changed a file,
  so a file that the user or another session edits while the agent works still blocks.
* A finding that a change of a helper file causes in a test from before the session does not block.
* A file that the agent writes through the shell, such as with `cat >`, counts at the end of a turn as an edited file
  does.
* A test that the agent writes and commits in the same turn no longer differs from HEAD at the end of the turn, so
  `scan-commit-tests` in the Git hook `post-commit` scans it instead.
* A finding on a line that an edit left alone does not reach the agent after the edit. In a test file,
  `check-changed-files` and `scan-commit-tests` report it. In a Markdown file or a comment, only `check-changed-files`
  with `[hook] stop-texts`, or a run of `check-markdown` or `check-comments` on the file, reports it.
