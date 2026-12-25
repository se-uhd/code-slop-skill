# Which findings do `check-files` and `check-changed-files` report?

## Decision Metadata

### Status

Accepted

### Date

2026-12-22

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

The hook configuration of a repository runs `check-files` after each edit and `check-changed-files` when the agent
tries to end a turn ([ADR 017](017-commands-without-knowledge-of-the-clients.md)). A command that exits with 1 blocks
the call and gives the agent its findings. `check-files` runs `check-markdown` on a Markdown file, `check-comments` on
a file in a language of `[comments] languages`, and `scan-tests` on a test file or a support file, and it compares the
baseline with HEAD after a change of the baseline or of a configuration file. Each of these checks reads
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
  session. At the end of a turn and at a commit, report the findings on every line.

## Decision(s)

The third option. An agent gets each finding of its edit once, and the end of a turn and each commit still check every
line. The first option needs the tool names and the paths of the edit events, which no command reads under ADR 017,
and it misses a file that the agent writes through the shell. The second option repeats the findings of a file at each
edit.

* `check-files <path>...` keeps the findings on the lines that `git diff -U0 HEAD` shows as added, and on every line of
  a file that HEAD lacks. The diff reads the file as text, without a text conversion, whatever attribute marks it. A
  line that an earlier edit of the turn changed counts again. Each worktree uses the configuration of its HEAD.
* With `--session <id>`, `check-files` reports a finding without a line once per session, such as a finding of the
  structure of an ADR. The session state keeps the hash of the path and the message of each such finding (`reported`).
* `check-files` turns a failure of the test scan, and `check-changed-files` a failure of any check, into a finding of
  its file without a line. The failure then blocks as a finding does, and `check-files` reports it once per session.
* A finding in a file that the call did not name stays, such as a finding of the comparison of the baseline with HEAD
  ([ADR 008](008-baseline-counts-that-only-fall.md)).
* `check-changed-files` checks every line of each file that differs from HEAD and of each untracked file that Git
  does not ignore, with the configuration of HEAD. It scans the test files and the support files among them, compares
  them with HEAD (`workaround`), and compares the baseline with that of HEAD (ADR 008). With `[hook] stop-texts`, it
  also runs `check-markdown` and `check-comments` on these files. It blocks the end of a turn by the rule of
  [ADR 003](003-end-of-a-turn-without-a-loop.md).
* The session state keeps no path of a changed file: `check-files` takes its paths from the call, and
  `check-changed-files` takes its files from Git, so a lost state loses no file.

## Consequences

* A half-written test of the user, or a file that another session in the same checkout edits, blocks the end of a
  turn.
* A file that the agent writes through the shell, such as with `cat >`, counts at the end of a turn as an edited file
  does.
* A test that the agent writes and commits in the same turn no longer differs from HEAD at the end of the turn, so
  `scan-commit-tests` in the Git hook `post-commit` scans it instead.
* A finding on a line that an edit left alone does not reach the agent after the edit. In a test file,
  `check-changed-files` and `scan-commit-tests` report it. In a Markdown file or a comment, only `check-changed-files`
  with `[hook] stop-texts`, or a run of `check-markdown` or `check-comments` on the file, reports it.
