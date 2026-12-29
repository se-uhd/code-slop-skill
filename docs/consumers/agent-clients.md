# Call the commands from agentic coding tools, Git hooks, and scripts

A consumer calls the commands of code-slop from the hooks of its agentic coding tools, from its Git hooks, and from its
scripts, each time through the wrapper script that `install-vendored-copy` copies into the repository
([Vendored copy](install.md#vendored-copy)).

## Commands for the hooks

The hooks of an agentic coding tool call five commands with plain arguments
([ADR 017](../adr/017-commands-without-knowledge-of-the-clients.md)). code-slop reads no event of an agentic coding tool
and writes no answer format of one. Each repository keeps its own hook configuration, in which one hook command per hook
reads the event with jq and calls one of these commands. Git runs the checks of a commit, also for a person
([Checks of a commit](../design/hook-checks.md#checks-of-a-commit)).

| Hook | Command | Arguments from the event | Checks |
| --- | --- | --- | --- |
| at the start of a session | `record-changed-files [--root <dir>]... --session <id>` | `--session` with the session ID | none; it records the changed and untracked files, so that only a file that changes later blocks the end of a turn, and `check-changed-files` compares the tests and the thresholds with this state instead of HEAD |
| before a shell command | `check-shell-command [--root <dir>]` | the command on stdin | the refusals of the push guard for a shell command |
| before an edit | `check-git-directory-paths [--root <dir>] <path>...` | the path of the edited file | the refusals of the push guard for the file of an edit, by its path |
| before a patch | `check-git-directory-paths [--root <dir>] <path>...` | the paths of the files that the patch writes | the refusals of the push guard for the files of a patch, by their paths |
| after an edit | `check-files [--root <dir>] [--session <id>] <path>...` | `--session` with the session ID, and the paths of the edited files | the files that an edit changed |
| at the end of a turn | `check-changed-files [--root <dir>]... [--session <id>]` | `--session` with the session ID | the changed and untracked files at the end of a turn |

Each command prints its findings, its refusals, and its notes on stderr. It exits with 0 when it finds nothing, with 1
for a finding or a refusal, and with 2 for a usage error or a check that could not run, such as without a jar. A flag
that the table does not name is a usage error, and so is an argument of a command that takes no path. A command acts in
the worktree of each `--root`, or of the working directory without the option. It cannot run with a folder outside a Git
repository, after an error of Git, or without Git, so it prints a row with the reason and exits with 2. `--session <id>`
takes any text, such as the session ID of the event, and only the commands that keep state between the calls of a
session take it ([Session state](../design/files.md#session-state)).

Each row names its kind after its place, as in `src/a.sh:3: [comment-that-is-not-a-reference] <message>`, and the rows
of a check keep the kinds of that check. `check-changed-files` heads its rows with `blocking-issues`, or with
`remaining-issues` where it does not block. With `--session`, it blocks again after a block only when a finding is gone
and no finding is new, whatever their lines ([ADR 003](../adr/003-end-of-a-turn-without-a-loop.md)). It never blocks for
the findings below `issues-outside-the-session`, in files that did not change after `record-changed-files` ran. Without
that record, every changed file counts ([ADR 016](../adr/016-issues-that-the-hook-commands-report.md)). It names a new
Markdown file with `new-markdown-file`, a configuration file that differs from that of HEAD with
`changed-configuration-file`, and Git hooks that Git does not run with `disabled-git-hooks`. A check that fails gives
`failed-check`, a comparison of the tests or the thresholds that fails gives `failed-comparison`, and the advice after
the findings has the kind `advice`. When Git fails to find the worktree or to list the changed files, the row has the
kind `failed-git-call` and holds the first line of the message of Git. A configuration of HEAD that Git cannot read
gives `unreadable-configuration-file`, one that is not valid TOML `invalid-configuration`, and a wrong value
`invalid-setting`. The push guard refuses with `no-verify-option`, `hooks-path-change`, or `code-slop-folder-change`
([Push guard](../reviews/push-guard.md)).

## Call the commands from an agentic coding tool

`install-vendored-copy` writes no hook configuration, so each repository calls the commands of the table above from the
hooks of its agentic coding tools, and each hook command calls one of them. `.claude/settings.json` and
`.codex/hooks.json` of code-slop show such hook commands, which run the jar that the checkout builds
([Hooks in a code-slop checkout](../design/checkout.md#hooks-in-a-code-slop-checkout)).

A hook command should pass `--` before the paths, so that a path that starts with `--`, such as a file `--root` in a
patch, stays a path and does not make the command of code-slop fail with a usage error. It should pass the folder of the
project with `--root`, such as `$CLAUDE_PROJECT_DIR` for Claude Code and the top level of the folder that a Codex event
names as `cwd`, because the agentic coding tool can run the hook in another folder. At the start of a session and at the
end of a turn, a hook command for Claude Code should pass the project and, when `cwd` is in another worktree of the
project, also that one, each with `--root` in one call ([ADR 003](../adr/003-end-of-a-turn-without-a-loop.md)), because
an agent there can still edit the project. For an event without `cwd`, the hook command should take the folder of the
hook, as `(.cwd // ".")` does in jq. Without jq, a hook command should print a note and let the call run, since it
cannot read the event.

A hook command should turn exit code 1 into a block with the output of the command of code-slop as the reason, and let a
call with exit code 2 run, so that a missing jar, a missing Java, or an error of Git does not stop the agent. In Claude
Code and Codex, a hook command blocks with exit code 2. A hook command before a shell command may skip the JVM for a
shell command that the push guard cannot refuse
([Calls that reach the guard](../reviews/push-guard.md#calls-that-reach-the-guard)).

At the end of a turn, the hook command should show every other output to the user, such as open findings or a note on a
missing jar. Claude Code and Codex display the field `systemMessage` of a JSON object on stdout with exit code 0. At the
start of a session, the hook command should call `record-changed-files` only for the source `startup` or `clear`, since
the agent can have changed files before a resume, a compaction, or a fork.

Before an edit, the hook command should pass the path of the edited file to `check-git-directory-paths`, which refuses
each edit of a Git configuration file and of the code-slop folder by its path. `.claude/settings.json` of code-slop
shows such a hook command.

## Text hooks

The text hooks check the comments and the Markdown files that an agent writes, through the same checks as the build
and with the same rules and suppression comments. The hooks give feedback where the agent can still fix the text. They
check files and no post, brief, report, or reply ([ADR 016](../adr/016-issues-that-the-hook-commands-report.md)), and
they leave the wording of a text to ai-slop ([ADR 020](../adr/020-prose-left-to-ai-slop.md)).

Each part is off until the `code-slop.toml` of a repository turns it on, except the feedback on the changelog and the
architecture decision records, whose rules are enabled by default:

| Part | Switch in `code-slop.toml` | Command |
| --- | --- | --- |
| Feedback after an edit to a comment, the changelog, or an architecture decision record | `[comments] languages`; the rules of `check-markdown` are enabled by default | `check-files` |
| A block at the end of a turn while a file that changed in the session has findings | `[hook] stop-texts = true` | `check-changed-files` |
| A question at the end of a turn about each new Markdown file of the session | `[hook] review-documents = true` | `check-changed-files` |

The commands read the configuration of HEAD, so a change takes effect after its commit:

```toml
[comments]
# Feedback after an edit to a comment of these languages, through check-comments.
languages = ["kotlin", "typescript"]

[hook]
# check-changed-files blocks the end of a turn while check-markdown or check-comments has findings in a file that
# changed in the session.
stop-texts = true
# check-changed-files with --session asks the agent whether each new Markdown file of the session records past events,
# such as test runs (ADR 014). It asks the agent to run the skill review-documents on such a file, so a repository with
# a vendored copy must list that skill in [install] skills.
review-documents = true
```

## Git hooks

A repository runs the checks of a commit in its own Git hooks: `post-commit` runs `scan-commit-tests HEAD`, and with
`[review] required = true`, `pre-push` runs `check-push` ([The pre-push hook](#the-pre-push-hook)). code-slop checks no
commit message. A repository that checks the subject and the line lengths runs `git-sumi --config <file> --file "$1"`
in `commit-msg`, pins git-sumi with mise and its checksum, as `mise.toml` of code-slop does, and states its commit
conventions in the configuration of git-sumi, as `config/sumi.toml` of code-slop does. A repository that also limits
the bullets of a message and their words installs the commit format check of ai-slop with its skill
`install-lint-hooks`, as code-slop does in `.ai-slop/`.

### The pre-push hook

With `[review] required = true` ([`[review]`](../reviews/require-review.md#review)), a repository runs `check-push`
from its own Git hook `pre-push` in `[hook] git-hooks-path`, as it runs its `commit-msg` and `post-commit` hooks.
`install-vendored-copy` writes no Git hook. The hook has one line after `#!/bin/sh`,
`exec sh <plugin-dir>/hooks/pre-push "$@"`, and a mise `[hooks] postinstall` that sets `core.hooksPath` turns the
directory on. Git runs a hook in the root of the worktree, so the relative path reaches the copy. The script
`hooks/pre-push` of the copy runs `check-push` through the wrapper script next to it without `CODE_SLOP_JAR`, so only
the jar that the mise configuration pins decides the push ([Push check](../reviews/push-check.md)). A hook of the
repository with more steps runs `sh <plugin-dir>/hooks/pre-push "$@" || exit 1` and passes on its standard input, which
holds the pushed refs. A hook with another command that reads the refs, such as `git lfs pre-push`, first saves them
with `refs=$(cat)` and passes them to both commands with `printf`. No command of code-slop reads the hook or the
`postinstall`, so a hook that lets a refused push go on goes unreported.

## Run a check from a script or a Git hook

`install-vendored-copy` copies the wrapper script to `<plugin-dir>/hooks/run-code-slop.sh`. The wrapper script runs a
code-slop command with Java 25 or later and the jar that the mise configuration of the repository pins, and passes on
the exit code. It reads the pin of `http:code-slop-cli` from the first of `mise.toml`, `.mise.toml`, `mise/config.toml`,
`.mise/config.toml`, `.config/mise.toml`, and `.config/mise/config.toml` that names the tool, as an inline table or as a
separate table `[tools."http:code-slop-cli"]`. It finds the jar and the pinned Java in the data directory of mise, so it
also runs without mise on the `PATH`, such as in a Git hook that the commit dialog of an IDE starts.

Git sets `GIT_DIR` for a hook in a linked worktree, and `git -C <dir> rev-parse --show-toplevel` then prints `<dir>`.
The wrapper script therefore finds the root from its own directory, without the `GIT_DIR` and `GIT_WORK_TREE` of its
caller, so a push and a commit from a linked worktree run the jar that the worktree pins. `GitHookScriptsTest` pushes
and commits from a linked worktree with the `pre-push` and `post-commit` hooks of a consumer
(`cli/src/test/resources/variants/hooks/`).

The wrapper script takes the first Java 25 or later in this order: the Java that mise pins, the Java of
`mise which java`, `JAVA_HOME`, and the `java` on the `PATH`. It skips a Java whose `release` file names an older
version. When the check cannot run, the wrapper script prints a note that names the cause and exits 2. The causes are a
missing Java 25, a missing jar, a jar that does not match the pinned checksum, and a machine without `sha256sum` and
`shasum`. The `pre-push` hook then stops the push, `post-commit` only reports, since Git ignores its exit code, and a
hook of an agentic coding tool should let the call run
([Call the commands from an agentic coding tool](#call-the-commands-from-an-agentic-coding-tool)). CI runs the same
check.

mise checks the checksum of a jar only when it installs a version. The wrapper script therefore compares the installed
jar with the checksum in `mise.toml` before each run, and for a stale jar, its note names the command that installs the
jar again. A checksum never changes without a new version ([Release](../release.md)).

Without mise, set `CODE_SLOP_JAR` to the jar or to its directory, and `JAVA_HOME` to a Java 25 or later. For a
directory, the wrapper script picks the `code-slop-cli` jar of the highest version, so that `2026-12_rev10` comes after
`2026-12_rev9`, and starts it through a hard link `.code-slop-run-<pid>.jar` next to it and removes the link after the
run, so that a build that replaces the jar does not end a run. Where the wrapper script cannot write the directory or
create the link, it starts the jar by its path, and a build during the run can then give the run the data of the new jar
([ADR 011](../adr/011-one-jar-per-run.md)). Git should ignore that directory. A script of the repository should keep its
name and usage and delegate to the wrapper script, such as for `plugin-dir = ".claude/code-slop"`:

```bash
#!/usr/bin/env bash
# scripts/scan-commit-tests.sh <commit>, as .githooks/post-commit calls it.
root=$(git rev-parse --show-toplevel)
"$root/.claude/code-slop/hooks/run-code-slop.sh" scan-commit-tests --root "$root" "$1"
```
