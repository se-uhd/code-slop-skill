# Does the code of code-slop name the agentic coding tools that call it?

## Decision Metadata

### Status

Accepted

### Date

2026-12-22

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

An agentic coding tool, such as Claude Code, Codex, or pi, runs a hook with an event in a format of its own, with its
own field names, tool names, and patch format, and it reads the answer of the hook in a format of its own. A release of
an agentic coding tool can change any of them. The checks of code-slop run in the hooks of each repository that uses it,
and some of them, such as the scan of the tests of a commit and the check of a push, also apply when a person works
without an agent.

## Considered Options

* One command that reads the events of each agentic coding tool and writes its answer format, with the tool names and
  the patch format of each agentic coding tool in its code.
* Commands with plain arguments, which each repository calls from the hooks of its agentic coding tools, and Git hooks
  for each check that Git can run, also for a person.

## Decision(s)

The second option, because a change of an agentic coding tool then needs a change of a hook configuration, not a release
of code-slop. The first option ties every repository to the release cycle of each agentic coding tool.

* The code of code-slop names no agentic coding tool. Each repository keeps its own hook configuration, in which one
  line per hook, the hook command, reads the event with jq and calls one command:
  * after a tool call that edits a file or applies a patch, `check-files [--session <id>] <path>...` with the paths of
    the edited files;
  * at the end of a turn, `check-changed-files [--session <id>]`;
  * before a shell command, `check-shell-command` with the command on stdin;
  * before a tool call that edits a file or applies a patch, `check-git-directory-paths <path>...` with the paths of the
    files that it writes.
* Each of these commands takes `--root <dir>` and acts only in the worktree of `--root`, or of the working directory
  without the option. Outside a Git repository, it exits with 0 without output.
* Every command of code-slop exits with 0 when it finds nothing, with 1 for a finding or a refusal, and with 2 for a
  usage error or a check that could not run. An error that ends a command gives 2, because 1 stands for findings. A
  finding outranks a check that could not run, so a command with both exits with 1. The wrapper script exits with 2
  when it finds no Java 25 or later, or no jar with the pinned checksum.
* The commands for the hooks print each finding and each refusal as a row with its place and its kind, and their notes,
  on stderr ([ADR 028](028-commands-of-the-cli.md) gives the form of a row).
* A line blocks the call when the command exits with 1, with the output of the command as the reason, and lets the
  call run when it exits with 2, so that a missing jar or Java never stops the agent. Without jq, a line prints a note
  and lets the call run. In this repository, each line ends with `[ $? -ne 1 ] || exit 2`, because exit code 2 of a
  hook blocks the call in Claude Code and Codex.
* Git runs the checks of a commit and of a push: `post-commit` runs `scan-commit-tests HEAD`, and `pre-push` runs
  `check-push`. A repository checks its commit messages with a tool of its own
  ([ADR 020](020-prose-left-to-ai-slop.md)).
* The state of a session is in `session-<hash>.json` in `<git-common-dir>/code-slop/`, with the SHA-256 of the
  session ID in its name, and a lock file serializes parallel calls. Only `check-files` and `check-changed-files`
  take `--session`. A state has no expiry, and a user may delete the states at any time, since a call without its
  state acts as the first call of its session.

## Consequences

* Each repository maintains the lines of its hook configuration and changes them when an agentic coding tool changes its
  event or answer format. `ClientConfigurationsTest` runs the lines of `.claude/settings.json` and `.codex/hooks.json`
  of this repository with jq on events, so that a line that no longer blocks a refused call fails the build.
* The plugin and its vendored copy hold no hook configuration, and no global configuration registers the commands
  ([ADR 001](001-one-jar-for-the-hooks-and-checks.md)), so each repository writes its own lines.
* No command reads an event, so no command gets the start of a turn or the name of the tool that changed a file.
  [ADR 008](008-baseline-counts-that-only-fall.md) states what the checks compare with instead,
  [ADR 016](016-issues-that-the-hook-commands-report.md) which findings `check-files` and `check-changed-files`
  report, and [ADR 003](003-end-of-a-turn-without-a-loop.md) when `check-changed-files` blocks the end of a turn.
* A person who commits or pushes without an agent gets the same checks of the commit and of the push as an agent.
