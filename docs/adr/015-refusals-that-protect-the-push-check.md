# Which commands and edits do the hooks refuse so that a push keeps its check?

## Decision Metadata

### Status

Accepted

### Date

2026-12-22

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

In a repository that requires review records, the Git hook `pre-push` runs `check-push`, which refuses a push that no
review record covers ([ADR 009](009-adversarial-review-before-a-push.md)). Git itself offers three ways around the hook:
`git push --no-verify` skips it, a change of `core.hooksPath` points Git to a folder without it, and a write into
`<git-common-dir>/code-slop/` can change the review records that it reads. The threat model of ADR 009 covers a careless
agent, not one that attacks the check. A careless agent writes the option or the path in the command that it types, such
as `git push --no-verify` after a push that the hook refused.

A check before a tool call runs inside the agentic coding tool. Codex and pi without a UI cannot show a question to the
user, so a question there becomes a refusal.

## Considered Options

* Parse each shell command with a parser of the shell grammar in the CLI, follow assignments, scripts, and
  directories, and ask the user about each form that the parser cannot decide.
* Refuse nothing before a call, and rely on the pre-push hook alone.
* Read each shell command as text with quote removal, refuse the three ways around the hook, ask the user nothing, and
  accept a list of forms that such a reading misses.

## Decision(s)

The third option. A careless agent writes the option or the path as text, so a reading of the text finds it. A guard of
the first option was wrong in almost every refusal and question. In the transcripts of Claude Code in four repositories
of the maintainer from 2026-11-26 to 2026-12-17, it refused 93 calls and asked 82 questions. In samples of 22 refusals
and 39 questions, 1 of each was right. The wrong ones stopped commands in scratch directories, scripts that quote the
forms of a push, and writes of files that mention the code-slop folder. Without a check before the call, a careless
`git push --no-verify` reaches the remote, and no command reports it afterwards.

In a repository that requires review records, the push guard, which `check-shell-command` and
`check-git-directory-paths` run, refuses these forms before the call runs, each with the kind of its row:

* `no-verify-option`: `git push`, or the program `git-push`, with a prefix of `--no-verify` from `--no-v` on. Git
  reads `--no-veri` and longer as `--no-verify` and rejects the shorter prefixes as ambiguous. `git push -n` is a dry
  run, for which Git runs the hook, so it runs.
* `hooks-path-change`, a change of `core.hooksPath`:
  * `git config` that removes the key or sets it to a folder other than `[hook] git-hooks-path`, such as
    `git config --unset core.hooksPath`. `git config core.hooksPath .githooks`, which `AGENTS.md` and the
    postinstall hook of mise run, stays allowed.
  * In a part with the word `git`, a word with the key and a `=`, such as `-c core.hooksPath=/dev/null` or
    `GIT_CONFIG_KEY_0=core.hooksPath`, and the key after `-c` or `--config-env`.
  * An edit of `config`, `config.worktree`, or `worktrees/<name>/config.worktree` in the common Git directory,
    whatever lines it changes.
* `code-slop-folder-change`, a write into `<git-common-dir>/code-slop/`, which holds the review records and the
  session states:
  * A shell command with a word that names the folder `code-slop`, not `code-slop-skill` or `code-slop.toml`, a form
    of the Git directory, such as `.git` or `$(git rev-parse --git-common-dir)`, and a write, such as `rm`, `mv`,
    `touch`, `sed -i`, `find -delete`, or an output redirection into a path with the name.
  * An edit of a file in the folder.

The guard reads a shell command as text, without a parser of the shell grammar. It joins the lines at a backslash
before a line break, splits the command into parts at a line break and at `;`, `&`, and `|` outside quotes, splits
each part into words, and removes the quotes and the escaping backslashes. It reads the command twice, once with
quotes across lines and once with each quote closed at the end of its line, so that an apostrophe in the body of a
heredoc cannot hide the lines after it, and it refuses what either reading refuses. It expands nothing and follows no
directory or script. `check-git-directory-paths` reads only the paths of an edit or of a patch, through the real
path of the nearest existing parent.

A refusal names the refused part and an alternative, such as a push without the option and then the review that the
hook names, or `code-slop write-review-record` for a record. The guard asks the user nothing. Every call that it does
not refuse runs, and so does each call for which the command cannot run and exits with 2
([ADR 017](017-commands-without-knowledge-of-the-clients.md)). A `[hook] git-hooks-path` that is no string names no
folder, so the guard then refuses every change of `core.hooksPath` instead of failing, which would let the call run.

Before a shell command, the hook command starts the JVM only when the shell command holds `--no-v`, `hookspath`, or
`code-slop` in any letter case, after the jq filter of the hook command removes each backslash before a line break, each
`$` before a quote, and then the quotes and the other backslashes. The other commands run without a JVM.

## Consequences

* An agent can push without a review through a form that the reading misses, and no command reports such a push
  afterwards. The guard leaves these forms open, because a search found no case that their refusal would have stopped.
  In 151,360 shell commands of Claude Code in two repositories from 2026-12-08 to 2026-12-27, no push skipped the review
  through them. The forms stood in test inputs, quoted text, scratch repositories, and changes of the hook itself during
  its development. The search did not cover scripts, tasks, program texts of an interpreter, other tools, and sessions
  that start in a tree without the hook configuration. The gap list:
  * a string that another shell runs, such as `bash -c 'git push --no-verify'` or `eval`;
  * a word from a variable, a pattern, or a brace list, such as `NV=--no-verify; git push $NV` or
    `rm -rf .g*/code-slop`, and a command substitution in double quotes, such as `echo "$(git push --no-verify)"`;
  * a directory change in an earlier command, an alias, a script, the program text of an interpreter, or a task of
    mise or make;
  * a shell command that writes a Git configuration file, such as `sed -i '/hooksPath/d' .git/config`, and
    `git config --remove-section core`, which the jq filter does not pass on;
  * a change of `pre-push` or of the wrapper script, such as `chmod -x .githooks/pre-push`;
  * a tool without a hook command in the hook configuration, such as a shell tool of an MCP server, and a session that
    starts in a tree without that configuration.
* The guard also refuses harmless commands, because it reads text: a refused form on a line of a heredoc or of a
  commit message of several lines, a write that names `.git/code-slop` of another repository, and a read of the
  folder beside a write elsewhere. The refusal names the part, so the agent passes the text in a file or splits the
  command.
* `check-push` refuses each pushed ref below `refs/code-slop/`, also from `git push --mirror`, so the guard leaves the
  refs of a push to it.
* Each repository calls `check-shell-command` before a shell command and `check-git-directory-paths` before an edit or a
  patch, from its hook configuration. The hook configurations of code-slop show such hook commands, in
  `.claude/settings.json` for the tool calls of Claude Code that edit a file and in `.codex/hooks.json` for
  `apply_patch` of Codex.
* The shell commands that the skills of code-slop show must pass the guard, which `SkillCommandsTest` checks.
