# Checks of the commands for the hooks

The hooks of an agentic coding tool call `check-files` after an edit and `check-changed-files` at the end of a turn, and
the Git hook `post-commit` runs `scan-commit-tests`
([ADR 017](../adr/017-commands-without-knowledge-of-the-clients.md)).
[Commands for the hooks](../consumers/agent-clients.md#commands-for-the-hooks) lists their arguments, their rows, and
their exit codes, and [Push guard](../reviews/push-guard.md) describes the refusals of `check-shell-command` and
`check-git-directory-paths`. [`[hook]`](../consumers/configuration.md#hook) turns parts of the checks off, and its
`tests = false` turns off every check of the tests and of the baseline in `check-files` and `check-changed-files`, but
not in `scan-commit-tests`.

## Checks after an edit

`check-files` checks the files that an edit changed, in the worktrees of the repository of `--root`, each with the
configuration of its HEAD. A Markdown file goes to `check-markdown`. A test file, or a file that a test loads, goes to
`scan-tests` (`ScanFiles.scanned`). When `[comments] languages` is set, any file in a language with an adapter, also a
script without an extension, goes to `check-comments`. A path of the baseline or of a configuration file goes to
`BaselineGuard`, which compares the baseline with that of HEAD, also after the edit deleted the file. The command skips
a file that Git ignores and a file outside the worktrees of the repository.

The command keeps only the findings on the lines that differ from HEAD, and with `--session`, it reports a finding
without a line once per session ([ADR 016](../adr/016-issues-that-the-hook-commands-report.md)). It takes the changed
lines from the hunk headers of `git diff -U0 HEAD`, and every line of a file that HEAD lacks. The session state keeps a
hash of the path and the message of each finding without a line (`reported` in [Session state](files.md#session-state)).
A finding of `BaselineGuard` in a file that the call did not name stays.

## Checks at the end of a turn

`check-changed-files` checks the files of the worktree that differ from HEAD and the untracked files that Git does not
ignore, with the configuration of HEAD. It scans the test files and the loaded files among them, compares them and the
build files with HEAD (`workaround`), and compares the baseline of the working tree with that of HEAD, also without a
changed file, since a shell command can raise the baseline. With `[hook] stop-texts`, it also runs `check-markdown` and
`check-comments` on these files. A failure of a check counts as a finding. The notes of the command name the Git hooks
that Git does not run (`GitHooks`) and a configuration file that differs from that of HEAD, which the command does not
read. A note names a suppression comment only for a finding that such a comment can cover: a finding of a rule of the
scan, or of `short-comment-lines` or `contract-has-doc-comment` in `check-comments` (`Issue.suppressible`). No comment
covers a finding of the comparison with HEAD, of a Markdown file, of the baseline, of the configuration, or of a
suppression comment itself, or a failure of a check, such as a file that the comparison with HEAD cannot read.

[Changes that weaken the tests](detectors.md#changes-that-weaken-the-tests) describes what `workaround` and
`BaselineGuard` report, and [ADR 008](../adr/008-baseline-counts-that-only-fall.md) states which changes of the baseline
pass.

Without `--session`, the command exits with 1 for every finding. With `--session`, it blocks the end of a turn once for
its findings, and again only when the findings are a strict subset of those of its last block
([ADR 003](../adr/003-end-of-a-turn-without-a-loop.md)). A call that does not block exits with 0, prints the remaining
findings under the row `remaining-issues`, and deletes the hashes of the last block, so the first call of the next turn
can block again. `cli/src/test/tla/CheckChangedFiles.tla` models this rule for TLC.

## Git hooks that Git does not run

`GitHooks` notes when the worktree has the Git hooks directory (`[hook] git-hooks-path`) and Git does not run these
hooks. `git rev-parse --path-format=absolute --git-path hooks` prints the directory in which Git looks for hooks:
`core.hooksPath` with `~` expanded, a relative path resolved against the root of the worktree, or `hooks` in the common
Git directory. git-config(1) resolves a relative `core.hooksPath` against the directory in which a hook runs, which
githooks(5) defines as the root of the worktree. `GitHooks` compares the directories in the file system, so `.githooks`,
`./.githooks/`, an absolute path, a path with `~`, and a symbolic link all name the same directory.

In a linked worktree, the hooks are on when `core.hooksPath` names the hooks directory of that worktree or of the main
worktree. A relative path such as `.githooks` names the directory in the worktree where Git runs the hook, with the
hooks of its branch. An absolute path in the configuration that the worktrees share names one directory for all of them,
such as the one in the main worktree, which exists as long as the repository does. The directory of another linked
worktree counts as off, because `git worktree remove` deletes it, and Git then does not run a hook or report an error. A
directory that the main worktree lacks, as on a branch without the hooks, counts as off as well.

## Question about new Markdown files

With `[hook] review-documents = true` and `--session`, `check-changed-files` adds a finding of the kind
`new-markdown-file` for each untracked Markdown file that Git does not ignore, without a check of its text
([ADR 014](../adr/014-timeless-documentation.md)). Its note copies from the rule sets the fix of the variation of
`timeless-documentation` for a record of events (`ChangedFiles.RULE`), so a change of that fix reaches the note. A block
names each file once per session, because the session state keeps the paths that a block named (`named`), and the
question follows the rule of the blocks above.

## Checks of a commit

Git runs the checks of a commit in its hooks, also when a person commits. code-slop checks no commit message, and a
code-slop checkout runs git-sumi in `commit-msg`
([Hooks in a code-slop checkout](checkout.md#hooks-in-a-code-slop-checkout)). `post-commit` runs
`scan-commit-tests HEAD` for each commit. The command scans the test files that the commit adds or changes against its
first parent, which for a merge are the files that the merge brings in, with the configuration of that parent, so that
the commit does not change the checks of itself, and a root commit uses its own configuration. It compares the files of
the commit with the parent (`workaround`), and it runs `BaselineGuard` against the parent when the commit changes the
baseline or a configuration file. A revision that names no commit gives a row of the kind `unknown-commit` and the exit
code 2.

Git ignores the exit code of `post-commit`, so a finding comes with a row of the kind `advice` to fix the tests and
amend the commit, or to add the suppression comment where the finding is of a rule of the scan, which such a comment can
cover. A test file that the scan cannot read is a finding as well, such as a file that the process may not open, or a
file that the working tree no longer holds. A suppression comment cannot cover such a file, so the advice is instead to
make it a regular file that code-slop may open and amend the commit, or to leave it out of the scan with a glob of
`[tests] exclude`. No command limits the size of a file or the time of a Git call, and the hook timeout of the agentic
coding tool ends a command that runs too long.
