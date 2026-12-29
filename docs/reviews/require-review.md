# Require a review before a push

A repository with `[review] required = true` needs a review record of each push
([ADR 009](../adr/009-adversarial-review-before-a-push.md)). The keys of `[review]` set the check, and the push guard
leaves the forms and the refs of the sections below open by design. [push-check.md](push-check.md) describes the check
of a push, [push-guard.md](push-guard.md) the refusals before a call of an agent, and
[review-records.md](review-records.md) the records.

## `[review]`

`check-push` refuses a push unless a review record without an open finding leads from a tree of the remote to the tree
of its tip, or the change holds only exempt changes ([ADR 027](../adr/027-a-record-of-the-pushed-tip.md)). For a push,
it reads the tables of the remote commit and of the default branch of the remote, and takes the stricter value of each
key. Without `required = true` in either table, it passes the push, and when neither table sets the key, it also prints
the note `missing-setting`. `write-review-record` writes the records only where the push guard applies
([review-records.md](review-records.md#record-store-and-lock)), and it takes the other keys, such as `exempt` and
`short-lines`, from the table at HEAD, as `show-review-plan` does. A key that no reader takes, a value of the wrong
type, and a limit below 0 fail `check-push`, `show-review-plan`, and `write-review-record` with the row
`invalid-setting`, also in the table of a commit on the remote.

| Key | Default | Meaning |
| --- | --- | --- |
| `required` | `false` | whether each push needs a review record, which `check-push` checks in the `pre-push` hook of the repository ([agent-clients.md](../consumers/agent-clients.md#the-pre-push-hook)). The push guard then refuses `git push --no-verify`, a change of `core.hooksPath`, and a write into `<git-common-dir>/code-slop/` before a shell command or an edit of an agent runs ([push-guard.md](push-guard.md)) |
| `exempt` | none | paths whose changes do not need a review, as globs or as `{ path = "<glob>", lines = "<pattern>" }` |
| `remotes` | none | the remotes whose commits count as pushed, besides the remote of the push, such as the origin of a mirror. `check-push` reads the refs of each entry with `git ls-remote`, so an entry names a remote or a URL, and an entry that `git ls-remote` cannot read adds no commit |
| `short-lines` | 100 | the changed lines of a review, without the exempt changes, below which a short review suffices, and the limit of a follow-up |
| `instructions` | `["AGENTS.md"]` | the globs of the files that hold instructions for an agent, such as `["AGENTS.md", "CLAUDE.md", "skills/**/*.md"]`. `show-review-plan` gives such a file every reviewer except the reviewer of the tests ([review-skills.md](review-skills.md#reviewers-of-a-changed-file)), and a glob without `/` matches the name in any folder |

An entry of `exempt` with `lines` exempts a change to the file only when each removed and added line holds a match of
the pattern, such as `{ path = "gradle.properties", lines = "^version=" }` for the version without the thresholds of
PIT. The first entry whose glob matches the file decides, as with the globs of `[tests.bats.bash-files]`, so an entry
with `lines` for one file can stand before a broader glob. A change to the configuration of code-slop or to a Git hook
is never exempt, and [push-check.md](push-check.md#exempt-changes) lists the other exempt changes.

## Threat model

ADR 009 states the threat model: The push check stops a careless agent, which skips the review by default or takes a
shortcut, and a person who forgets the review, not an agent that attacks the check. The push guard reads a command as
text and refuses the forms that a careless agent writes in its work, such as `git push --no-verify`,
`git -c core.hooksPath=/dev/null push`, `git config --unset core.hooksPath`, `rm -rf .git/code-slop`, and
`touch .git/code-slop/x` ([ADR 015](../adr/015-refusals-that-protect-the-push-check.md)). A form that builds the
option or the path where the text does not show it, which only an agent that attacks the check writes, passes, and no
command reports such a push afterwards. The gap list of ADR 015 names the kinds of such forms, and these examples
belong to them as well:

- a string that another shell reads from a pipe, such as `base64 -d x | sh`;
- a program text of an interpreter that builds the path, such as `python3 -c` with `".g" + "it/code-slop"`;
- an input preprocessor of `less` that changes the check, such as
  `LESSOPEN='| git config core.hooksPath /dev/null %s' less README.md`.

A form of these kinds is therefore not a defect of the guard. The guard covers only the calls and the sessions that
[push-guard.md](push-guard.md#calls-that-reach-the-guard) names, and within this boundary, it leaves the gaps below,
which a user can avoid or check.

## Forms that the refusals do not read

- The guard reads the words of a command as written, after quote removal. It expands no variable, pattern, brace list,
  or escape of `$'...'`, so `rm -rf .g*/code-slop`, `rm -rf .gi{t,}/code-slop`, `git push $'--no-\x76erify'`, and
  `rm -rf "$GIT_DIR/code-slop"` pass, and so does `.GIT/code-slop` on a file system that ignores case.
- A command substitution in double quotes is one word, so `echo "$(git push --no-verify)"` passes, and so does a
  command substitution with more text after it in its word, as in `$(git push --no-verify)x`, or inside a `${...}`, a
  `$[...]`, or a subscript, as in `a[$(git push --no-verify)]`.
- A quote inside a command substitution in double quotes ends the outer quote for the guard, so a later apostrophe can
  hide the rest of the line, as in `git commit -m "$(echo "it's")" && git push --no-verify`.
- An output redirection into a command substitution that blanks split, as in
  `echo x > $(git rev-parse --git-common-dir)/code-slop/x`, passes, because the target is the first word only. The same
  command with the command substitution in double quotes is refused.
- A write into the folder through a command that the list of writes lacks passes, such as
  `git worktree add .git/code-slop/w`, `git clone . .git/code-slop/c`, `tar -xf a.tar -C .git/code-slop`, `install`,
  `perl -pi`, or an interpreter.
- The guard follows no directory and no symbolic link, and it reads each command on its own, so `cd .git` in one
  command and `rm -rf code-slop` in the next pass, and so does a path through a symbolic link to the folder.
- `GIT` on a file system that ignores case and the `=git` of zsh do not count as git, so the guard does not check a
  push through them before it runs. An alias, a function of the shell profile, a script, and a mise or make task hide
  the command as well.
- Git runs the values of keys such as `core.fsmonitor`, `core.sshCommand`, and `sequence.editor`, and of variables
  such as `GIT_SSH_COMMAND` and `GIT_SEQUENCE_EDITOR`, as commands that the guard does not read. The same holds for
  `git rebase --exec`, `git bisect run`, and `git submodule foreach`.
- Beside the forms that [push-guard.md](push-guard.md#refused-forms) refuses, a change of `core.hooksPath` passes: a
  shell command that writes a Git configuration file, such as `sed -i '/hooksPath/d' .git/config` or
  `cp cfg .git/config`, an include, an alias such as `git p` for `push --no-verify`, a global configuration through
  `HOME`, `XDG_CONFIG_HOME`, or `GIT_CONFIG_GLOBAL`, and the key in a part without `git`, as in
  `export GIT_CONFIG_COUNT=1 GIT_CONFIG_KEY_0=core.hooksPath` before a push. A recursive rename across the repository,
  as in `grep -rl X . | xargs sed -i`, also enters the Git directory, so check `git config core.hooksPath` and
  `git status` after it, and take the paths from `git grep -l` or `git ls-files` instead.
- These forms of `git config` remove `core.hooksPath` without the key and pass, also with an option such as `--local` or
  `-f .git/config`: `git config --remove-section core`, `git config remove-section core`,
  `git config --rename-section core <name>`, `git config rename-section core <name>`, and, with an editor that removes
  the line, `git config -e`, `git config --edit`, and `git config edit`. The jq filter of the hook commands does not
  pass them on to the guard ([push-guard.md](push-guard.md#calls-that-reach-the-guard)). At the end of the turn,
  `check-changed-files` names the Git hooks that Git no longer runs (`disabled-git-hooks`,
  [hook-checks.md](../design/hook-checks.md#git-hooks-that-git-does-not-run)).
- A change of the Git hook `pre-push`, of `<plugin-dir>/hooks/pre-push`, or of the wrapper script, such as
  `chmod -x .githooks/pre-push`, passes, and no command reports it, so a push after such a change runs without the
  check.

## Refs that the guard does not protect

- The guard does not protect the upstream of a branch, the push remote, or the refs below `refs/remotes/`, so
  `git branch -u` or `git update-ref refs/remotes/origin/main` can change the commits from which the guard reads
  `[review]`, while the `pre-push` hook still reads the refs that the remote advertises.
- A push into the clone itself, such as `git push . HEAD:refs/remotes/origin/main`, can move a remote-tracking ref from
  which the guard reads `[review]`.

## Decision of the guard

[push-guard.md](push-guard.md#repositories-where-the-guard-applies) gives the commits whose configuration decides
whether the guard applies. That rule leaves these gaps:

- The commands take the default branch of a remote from `refs/remotes/<remote>/HEAD`, else `main`, else `master`, so
  after the server renames its default branch, or in a clone without that ref whose default branch has another name,
  run `git remote set-head <remote> --auto`, so that a branch older than `[review] required = true` stays guarded.
- A `[review] required = true` that only another linked worktree has committed, and that no remote holds yet, does not
  guard a session in this worktree, so push the commit that sets it, or start the session in that worktree.
- The commands read the configurations of the push guard without a fetch only with Git 2.44 or later. With an older Git,
  a command in a blobless clone whose remote does not answer waits until the hook timeout of the agentic coding tool
  ends it, so update Git. `BaselineGuard`, which compares the baseline of the test scan with an earlier one, reads with
  a fetch in any version of Git ([files.md](../design/files.md#paths-in-configuration-files)).
