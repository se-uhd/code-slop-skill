# Push guard

The push guard refuses three forms that a careless agent writes, in a repository that requires review records:
`git push --no-verify`, a change of `core.hooksPath`, and a write into `<git-common-dir>/code-slop/` by anything but the
code-slop CLI. [ADR 015](../adr/015-refusals-that-protect-the-push-check.md) records the decision and the forms that the
guard leaves open, and [ADR 009](../adr/009-adversarial-review-before-a-push.md) the threat model. The `pre-push` hook
checks the records of each push that runs it ([agent-clients.md](../consumers/agent-clients.md#the-pre-push-hook)),
and the guard keeps a careless agent from skipping that hook. No command reports a push that skipped the hook
afterwards. The code is in `cli/.../hook/`.

`check-shell-command` reads a shell command on stdin, and `check-git-directory-paths` takes as arguments the path of the
file that a tool call edits or the paths of the files that a patch writes, without their content. Both commands take
`--root <dir>`, and where Git finds no worktree, each prints the reason and exits with 2. The guard asks the user about
nothing, and it lets every other call run.

## Calls that reach the guard

The guard checks only the calls for which a hook command in the configuration of a repository runs one of these commands
before the call runs ([agent-clients.md](../consumers/agent-clients.md#commands-for-the-hooks)). An agentic coding tool
reads that configuration from the tree in which the session starts, so the guard covers a session that starts in a tree
with it. A session that starts in a tree without the configuration, such as a linked worktree on a branch that is older
than it, does not run the guard, and no change in a tree can reach it. A tool call without a hook in the configuration,
such as a call of a shell tool of an MCP server or of the terminal tool of an IDE, does not reach the guard either.

Each command that the guard can refuse holds `--no-v`, `hookspath`, or `code-slop` in any letter case once each
backslash before a line break is removed with that line break, then each `$` before a quote, and then the quotes and the
other backslashes. A hook command before a shell command may therefore start the JVM only for such a command, as ADR 015
describes and as the configurations of this repository do. `ClientConfigurationsTest` runs their hook commands with jq
on an event for each row of `variants/hooks/refusals.txt` and for each kind of tool call that edits a file.

## Repositories where the guard applies

Each call decides whether the guard applies (`ReviewRequirement.applies`), so a fetch, a branch switch, or a commit that
makes a push need review records takes effect at the next call. The guard applies where the configuration of HEAD in the
worktree requires review records, or where the configuration of the upstream commit of the branch or of the default
branch of a remote does (`ReviewRequirement.deciding`), so that neither a commit by the agent nor a branch that is older
than `[review] required = true` turns the guard off. The default branch of a remote is the first of `HEAD`, `main`, and
`master` in `refs/remotes/<remote>/` (`RemoteCommits.defaults`). `git init` names the first branch `master` by default,
and Git 3.0 will change this name to `main` ([git-init](https://git-scm.com/docs/git-init)). Where none of these refs
exists, as in a new repository without a remote, the clone does not show the default branch of a remote. Only the
configurations of HEAD and of the upstream commit then decide.

A configuration requires the records when its `review.required` is true or has a value of another type, such as
`required = "true"`, when it is not TOML, and when Git cannot read it without a fetch, as a blob that a partial clone
lacks or with a damaged HEAD (`ReviewRequirement.requires`). For these decisions, the CLI reads each committed
configuration only from the objects in the clone, with `GIT_NO_LAZY_FETCH=1`, which Git honors from version 2.44 on. An
uncommitted change of the configuration therefore does not turn the guard off.

## Reading of a command

The guard reads a shell command as text, without a parser of the shell grammar (`CommandText`). It removes each
backslash before a line break with that line break, as bash does before it reads the tokens. A line break, and a `;`,
`&`, or `|` outside quotes, end a part of the command, except the `&` and the `|` of a redirection, as in `2>&1`, `&>`,
and `>|`. Blanks separate the words of a part, a `<` or `>` ends a word, and the word after a `>` is the target of an
output redirection. A number right before a `<` or `>` names a file descriptor and is no word. A word loses its quotes
and the backslashes that escape a character. Single quotes keep every character, double quotes and `$"..."` keep the
character after a backslash before `"`, `\`, `$`, or a backtick, `$'...'` keeps the character after a backslash before
`'` or `\`, and outside quotes, a backslash keeps the character after it. A `#` at the start of a word starts a comment
up to the end of its line. Parentheses, braces, and backticks stay in their words, and the rules below read a word
without the parentheses, braces, backticks, and `$` at its ends, so `$(git` reads as `git`. A variable assignment whose
value is a command substitution reads as its value, so `out=$(git` reads as `git` as well.

The guard reads the command twice and refuses what either reading refuses: once with each quote up to its closing quote,
also across lines, and once with each quote closed at the end of its line at the latest. An apostrophe in the body of a
heredoc, as in `don't`, therefore does not hide a push on a later line, and the first reading refuses a push after a
quoted text of several lines, as after the body of `git commit -m "<message>"`. The guard reads the body of a heredoc
and the lines of a quoted text as commands, so it also refuses a refused form on a line of a commit message, and the
refusal asks the agent to pass such a text in a file.

## Refused forms

The guard refuses:

- a part with the word `push` after a word `git`, or with the program `git-push`, when a later word of the part is a
  prefix of `--no-verify` from `--no-v` on. Git takes `--no-veri` and the longer prefixes as `--no-verify` and refuses
  the shorter ones as ambiguous with `--no-verbose`. `git push -n` is a dry run, for which Git runs the hook, and
  `git commit --no-verify` skips only the hooks of a commit, so both run.
- in a part with a word `git`, a word that holds `core.hookspath` in any letter case and a `=`, as
  `-c core.hooksPath=<value>`, `--config-env=core.hooksPath=<variable>`, and `GIT_CONFIG_KEY_0=core.hooksPath` do, also
  with the hooks folder as the value, and the key `core.hooksPath` after `-c` or `--config-env`. The guard also refuses
  `git config` with the word `core.hooksPath` after `config`, unless the command reads the key or sets it to the hooks
  folder. A command reads the key when a word before the key is `--get`, `--get-all`, `--get-regexp`, `--get-urlmatch`,
  `get`, `-l`, `--list`, or `list`, or when no word follows the key and no word before it is `--unset`, `--unset-all`,
  `unset`, `--replace-all`, `--add`, `-e`, `--edit`, or `edit`. The hooks folder is the folder of
  `[hook] git-hooks-path` in the configuration of HEAD, relative to the worktree with or without `./` and a trailing
  `/`, or as its absolute path, so `git config core.hooksPath .githooks`, which `AGENTS.md` and the postinstall of mise
  run, passes. A value of `[hook] git-hooks-path` of another type, such as an array, names no folder, so the guard then
  refuses every change of `core.hooksPath` (`GitHooksPath.orNone`), and the refusal names the key instead of a folder.
  The guard reads the value only for a command that names `core.hooksPath`. Another word with `hooksPath`, as in
  `git grep hooksPath`, passes.
- each edit of `config` or `config.worktree` of the common Git directory or of `config.worktree` of a linked worktree,
  compared as real paths. The guard reads the path alone, so it also refuses an edit that keeps `core.hooksPath`, such
  as a change of a remote URL, and the refusal names `git config <key> <value>` for such a change. A comparison of the
  content would have changed no decision: In the transcripts of Claude Code from 2026-12-07 to 2026-12-27, none of
  25,851 edit calls named a file below `.git`. A shell command that writes the file runs, because a refusal would have
  stopped only harmless commands: All 46 commands with such a write in two repositories were test inputs, quoted text,
  or work in scratch repositories.
- a command with a word that holds the name `code-slop`, a form of the Git directory, and a write. No letter, digit,
  `_`, `.`, or `-` may follow the name, so `code-slop-skill` and `code-slop.toml` do not hold it. A form of the Git
  directory is `.git` as a name of its own, which `.gitignore` and `.github` are not, the absolute or the real path of
  the common Git directory, or one of the options `--git-dir`, `--git-common-dir`, `--absolute-git-dir`, and
  `--git-path` of `git rev-parse`. A write is a command `rm`, `rmdir`, `unlink`, `mv`, `cp`, `ln`, `touch`, `mkdir`,
  `tee`, `truncate`, `dd`, `rsync`, or `chmod`, also through its path, `sed` with an option that starts with `-i` or
  `--in-place`, the word `-delete`, as in `find -delete`, or an output redirection into a target that holds the
  name. The three can be in different words and parts of the command, so the guard refuses
  `rm -rf "$(git rev-parse --git-common-dir)/code-slop"`, `cd .git && rm -rf code-slop`, and
  `d=.git/code-slop; rm -rf "$d"`, and also a read of the folder beside a write elsewhere, such as
  `ls .git/code-slop/reviews && rm -rf build` or `cp .git/code-slop/reviews/<id>/report.md /tmp/`. A command that reads
  the folder and writes nothing passes, also with an output redirection into another file, as in
  `jq . .git/code-slop/reviews/<id>/record.json > /tmp/record.json`, and so does a call of the CLI, which writes the
  folder itself, without a write command and a form of the Git directory.
- an edit with a path below the real path of the code-slop folder, also through a symbolic link. The CLI writes the
  folder without a tool call that edits a file.

The guard does not refuse a form that its reading of the text misses, and it reads only the commands that a hook command
passes to it. [require-review.md](require-review.md#forms-that-the-refusals-do-not-read) lists these forms, and
`RefusalsTest` runs the guard on each row of `variants/hooks/refusals.txt`: the forms that it refuses, each with its
kind and its refused part, and the controls and the forms of the gap list that run.

## Output of a refusal

A refusal is a line `[<kind>] <reason>` on stderr, and the command then exits with 1. The kind is `no-verify-option`,
`hooks-path-change`, or `code-slop-folder-change`. The reason names the refused part in backticks and what to do
instead, and a command with two refused parts gets both refusals. The refused part is the part of the command as
written, after the line continuations are joined. For a write into the code-slop folder, it is the first part that
writes, and the reason names the word that holds the name of the folder. An error in the guard ends the command with
exit code 2, and the call runs ([ADR 017](../adr/017-commands-without-knowledge-of-the-clients.md)).
