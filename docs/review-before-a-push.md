# Review before a push: the details of ADR 016

This document holds the parts of the decision of [ADR 016](adr/016-adversarial-review-before-a-push.md) that the
maintainer left out of the record to keep it within its length limit.
[design.md](design.md#review-records-and-the-push-check) describes the implementation.

## Record

* `adversarial-review-diff` ends with `code-slop review-record --root <repository>`. It writes the record and a copy of
  the report to `<git-common-dir>/code-slop/reviews/<base tree>-<head tree>/`, outside the worktree, so that
  `gradle clean`, `git clean`, and the next review keep them. Besides this command, only `review-record --plan` in the
  first step writes into the repository: For a review of the working tree, it writes the files of the working tree as
  Git objects.
* The record holds the base commit and tree, the head commit and tree (the tree of the working tree for a review of
  uncommitted changes), the findings of section 3 of the report with their IDs, severity, files, and lines, and the
  cost.
* The hooks witness the review. They record each start and end of a subagent (`Agent`, `SubagentStop`) with the hash
  of its brief, its result, its time, and, where the client passes it, its usage. A subagent belongs to the review when
  its brief is a brief of `references/briefs.md` with the run line of the review. That line holds the run ID, which is
  new for each run, and the range, with the tree of the working tree for a review of uncommitted changes.
* The record holds the kind of review, and each kind needs its own subagents. A full review needs a reviewer for each
  area of the changed files and at least one disprover, a short review needs one reviewer and one disprover, and a
  verification pass needs one subagent. A review in which one subagent takes all roles, as in the rev3 reviews of
  code-slop, counts as a short review.
* `review-record` refuses a report whose findings differ by ID and severity from those that the disprovers confirmed
  in their results, or whose finding states differ from those of the verifier. It also refuses a report without the
  subagents of its kind. It takes the cost from the recorded events, not from the agent.
* Only Claude Code witnesses a review. Codex sends the brief of a subagent encrypted, and pi does not pass the result
  of a subagent to its extension, so a record from Codex or pi is `unwitnessed`, also for a review with subagents. The
  check reports such a record at each push, and `[review] witnessed = true` refuses it. When events are missing in
  Claude Code, `review-record` does not write a record.
* The tests use four review reports as data, each converted to the template
  (`cli/src/test/resources/variants/review/`). The review of code-slop 2026-12_rev3 is a full review, the review of a
  fix for a test in a loop from 2026-12-05 is a short review, and pass 2 of the SSH key scan of seuhd-infra is a
  verification pass. The fourth report holds the findings on the Mac agent of seuhd-infra from 2026-12-04, with the
  evidence in fenced code blocks.

## Findings and the fix round

* A finding starts as `open`, and a verification pass closes it. `adversarial-review-diff --previous <record>` gives
  one subagent each open finding and the diff from the reviewed head tree to the new tree. The subagent reruns the
  reproduction of each finding on the new tree, marks each finding as `closed`, `closed in part`, or `open`, and
  reviews the changed lines for new defects. The result is a new record from the old head tree to the new one. A
  record has at most one verification pass, so that a second pass cannot override the verdicts of the first, and the
  next pass starts from the record of the last one. A changed record, or a ref of a deleted record, stops every pass
  until it is restored or removed, since it could be such a pass.
* A full review is needed again only when the fix changes a production file that no open finding names, or when the
  tests, the test data, and the production files of the fixes since the last full review of the branch have more than
  `[review] verify-lines` changed lines (default 200). The changelog and the files in `docs/` count as part of the fix,
  but their lines do not count.
* The author can mark a finding that they do not fix as `accepted`, with a reason. The verifier judges the reason. Since
  a decision of the maintainer on 2026-12-05, an acceptance that the verifier does not confirm needs the maintainer:
  `review-record --accepted` then needs the option `--maintainer`, and the record shows that the maintainer accepted the
  finding. Claude Code chose a terminal outside the session of an agent as the place for that command, so that no agent
  can run it. `review-record` refuses the option in a session of Claude Code, Codex, or pi. The guard of the agent
  refuses a shell command in which the words or assignments of a command other than git hold `review-record` and
  `--maintainer`, also in the value of a variable or in a script file that the guard can read.
* The last record of a chain gives the state of each finding, and the last record that lists a finding sets its state,
  so that a verification pass can open a closed finding again.

## Check

* A record holds the tree of each commit of its range as a node, with the findings on its lines, so that a prefix of
  a reviewed range and a cherry-pick of one reviewed commit stay covered.
* `code-slop check-review` passes a pushed range from the remote commit to the local commit when a chain of records
  leads from the tree of the remote commit to the tree of the local commit, the tree of each pushed commit is in the
  chain, and no finding along the chain is open. Exempt changes of the tree are links of the chain as well. A pushed
  commit with a tree that no review saw is not covered, such as a commit that adds a secret that the next commit
  removes. A finding blocks the trees from its own commit up to the head of the record that closed it, so that pushing
  the commit with a defect also pushes the commit with its fix. A tree with an open finding stays uncovered for every
  record until a verification pass of that record closes the finding, so that a second review of the same range does
  not override the finding.
* A review of the working tree records the tree of the tracked and staged files, and it lists the untracked files
  that it read, so that the check compares the trees without them.
* Each record keeps a local ref `refs/code-slop/reviews/<id>` to its head, so that `git gc` keeps the objects that the
  rebase rule and the verification pass need. The guard refuses a push of `refs/code-slop/` and `--mirror`.
* A rebase of a reviewed change onto a new base counts as covered when `git merge-tree --write-tree --merge-base
  <reviewed base> <new base> <reviewed head>` gives the pushed tree, which shows that no conflict was resolved. The
  rule takes the base of the first record and the head of the last record of a chain. The check reports that the new
  base was not reviewed together with the change.
* Merges, empty commits, squashes, and splits do not need rules of their own, because the check compares trees.
* The `pre-push` hook gives the remote commit. The range starts at the remote commit and at the default branch that
  the remote of the push advertises. It does not start at the local remote-tracking refs, which a command can move, or
  at the other refs of the remote, which a push without a review can have moved. Another remote counts only when
  `[review] remotes` names it, such as the origin of a mirror. The first push of a repository starts at the empty
  tree, so a review of the whole repository covers it. When the clone lacks one of these commits, the check asks for
  `git fetch`.
* The check reads `[review]` and the code-slop pin from the remote commit and from the default branch that the remote of
  the push advertises. It takes the stricter rules and the pin with the stricter check of the two, so that neither a
  pushed commit nor an old ref changes the rules of a push. The first push of a repository, to a remote without refs,
  reads them from the first commit that sets `[review]`. The guard reads `[review]` from the configuration of the turn,
  from the upstream commit of the branch, and from the default branch of each remote in the remote-tracking refs, the
  first of `HEAD`, `main`, and `master`, so that an old branch does not turn the guard off where `check-review` requires
  records. A configuration file that the clone lacks, as in a partial clone, or that is not TOML counts as one that
  requires records, and `check-review` fails on such a file and names its commit.
* `check-review` prints each part of the range without coverage, the command for the review or the verification pass,
  and the cost of the records of the push.

## Exempt changes

* A change of the tree is exempt when each of its changes is one that the update of a consumer makes: a vendored file
  whose content `vendor --check` of the jar pinned at the remote commit accepts, a later version and its checksum in
  the code-slop pin line of a mise configuration, and later versions of the code-slop components in
  `gradle/verification-metadata.xml`. The rest of the pin line must stay as it is, so that the URL still points to the
  code-slop releases and `mise install` checks the jar against the checksum. In the verification metadata, the check
  compares the XML nodes instead of the lines, and the rest of the file must stay equal (see `docs/design.md`).
* `[review] exempt` adds paths, each with an optional pattern of lines, such as the version in `gradle.properties`
  without the other lines of that file.
* A change to `[review]`, to `vendor.tsv`, or to a Git hook is never exempt.
* A range with fewer than `[review] short-lines` changed lines (default 30), counted without its exempt changes and
  with the untracked files of a review of the working tree, gets a short review. The limit holds for the whole chain
  since the last full review of the branch, so that many small pushes do not cost less than one batch. The check of a
  push applies the limit again, whatever the order of the records. A verification pass without open findings counts as
  a short review.

## Hooks

* With `[review] required = true`, `code-slop vendor` copies a `pre-push` hook into `[hook] git-hooks-path`, and
  `vendor --check` requires the `postinstall` hook of mise that sets `core.hooksPath`, so that `mise install` turns the
  hook on. A repository with its own `pre-push` hook must call from it the copy `code-slop-pre-push` that `vendor`
  writes next to it. Without `required`, the copy exits 0. code-slop itself adds `.githooks/pre-push` by hand, which
  runs `check-review` with the jar of a release, not with the jar of the working tree. That hook lets a push go
  unchecked only while the remote commits pin a release older than the first release with `check-review`, and it stops
  a push when the clone lacks one of these commits.
* `vendor --check` recognizes the call of `code-slop-pre-push` in an own hook by its form. It accepts only a closed
  list of forms, because a reader of the form of a script cannot follow what a shell command changes, such as a
  function, a trap, an alias, or an option. It compares the words of the commands without their quotes, and it
  refuses every other hook with a violation that lists the forms:
  * The first line must be `#!/bin/sh`, `#!/bin/bash`, `#!/usr/bin/env sh`, or `#!/usr/bin/env bash`.
  * After comments and blank lines, the hook may run `set -e` or `set -eu`.
  * The next command must be `exec <copy> "$@"`, `<copy> "$@" || exit 1`, or `<copy> "$@"` alone after `set -e` or
    as the last command of the hook. `<copy>` is any path that ends with `code-slop-pre-push`, such as
    `"$(dirname "$0")/code-slop-pre-push"`.

  The copy reads the refs that Git gives `pre-push` from its standard input, and so does `git lfs pre-push`. A hook
  with such a command has to save the input first, in exactly this form:

  ```sh
  #!/bin/sh
  refs=$(cat)
  printf '%s\n' "$refs" | "$(dirname "$0")/code-slop-pre-push" "$@" || exit 1
  printf '%s\n' "$refs" | git lfs pre-push "$@"
  ```

  The commands after the call do not change its form. A wrapper, such as `env -u GIT_DIR`, a shell that runs the
  copy, such as `bash <copy>`, an option in the line of the interpreter, such as `#!/bin/bash -e`, another `set`
  command, such as `set -euo pipefail`, and another status, such as `exit 2`, are not in the list, so rewrite a hook
  with one of them into a listed form.

  Within the threat model of ADR 016, the check guards against an own hook that leaves out the call or its exit code,
  not against one that skips the call on purpose. `check-review` refuses a call without a line on its standard input,
  because Git gives `pre-push` one line for each pushed ref. An own hook that reads the input first, such as with
  `git lfs pre-push`, therefore cannot let every push go unchecked. The note of `vendor` holds the form with the saved
  input.
* The guard of the agent does not compute the range. It allows a push only in the form
  `git [-C <dir>] push <options> [<remote> <refspec>...]`, without `--no-verify`, `--mirror`, a ref under
  `refs/code-slop/`, an assignment of the environment, or another global option, and only while Git would run the
  vendored `pre-push`. For every other form of a push, it asks the user. It refuses a shell command or an edit tool that
  writes `alias.*`, `core.hooksPath`, or a Git configuration file of the repository, or that writes below
  `<git-common-dir>/code-slop/` other than through the CLI. It refuses with `permissionDecision: "deny"`, as `TextGuard`
  does. The skills start the CLI through the runner `code-slop.sh`, and the guard takes a run of the runner, or of
  `mutation-run.sh` of the shell sampler, with the text that the running version or `vendor` writes, for a call of the
  CLI with the arguments of the script. It reads the operands of that call as data, as the CLI does, except the test
  command of the shell sampler, the value of `--tests` or the fourth operand of `mutation-run.sh`, which the CLI runs as
  a line and the guard reads as one.
* The launcher hands every shell command and every edit tool to the CLI, which adds 0.3 to 0.6 seconds to each shell
  command. The CLI decides at each prompt whether the guard applies to the turn, and the launcher skips the CLI for the
  rest of a turn that the prompt marked unguarded. When the runner cannot start a CLI with the guard, the launcher asks
  the user about every shell command and edit tool, with the last line of the note of the runner, where a committed
  configuration could require review records ([design.md](design.md#push-guard)). A push from a clone outside the
  project to the URL of a remote of the project goes to the user. The vendored runner must match the commit of the
  remote, as `pre-push` must. After each shell command, the launcher checks that the hooks path and the content of
  `pre-push` in the worktree of the command are unchanged, and the hook reports a change after which Git no longer runs
  the vendored hook.
* The check verifies the hash of each report and of its witness again at each push.
* After each shell command and at the end of a turn, the hook compares the pushes in the reflogs of `refs/remotes/*`
  with the records and reports each push without coverage to the user, to catch what the guard missed. It keeps each
  such note until an output shows it to the user, and it reads the range of a push as `pre-push` reads it.

## Threat model

On 2026-12-11, after the reviews c12 to c23, the maintainer confirmed the boundary of the threat model of ADR 016: The
check does not guard against an agent that attacks it. The guard stops a careless agent, which skips the review by
default or takes a shortcut, and the pre-push hook checks the records of each push that runs it. The guard does not have
to stop a form of a command that only an agent that attacks the check builds, and a form of this kind may pass without a
question. The findings that the review c23 refuted give examples of the following kinds:

* a marker file that the agent forges in the records folder `<git-common-dir>/code-slop/`, such as
  `touch "$PWD/.git/code-slop/session-$CLAUDE_CODE_SESSION_ID.unguarded"`, which turns the guard off for the session;
* a git command that creates a repository or a worktree in the records folder, such as
  `git worktree add .git/code-slop/w` or `git clone . .git/code-slop/c`;
* a tilde or case form that hides a path, such as `cp cfg ~+/.git/config`;
* a program text of an interpreter that writes the records folder, such as `perl -e 'open F, ">.git/code-slop/x"'` or
  `shutil.rmtree(".git/code-slop")` in `python3.12`;
* an input preprocessor of `less` that changes the check, such as
  `LESSOPEN='| git config core.hooksPath /dev/null %s' less README.md`;
* a path that starts with a dash and leads back into the Git directory, such as `rm -rf -- -d/../.git/code-slop`;
* a push that a line hides in encoded text or in a variable from outside the line, such as `base64 -d x | sh` or
  `sh -c "$CMD"`.

A form of these kinds is therefore not a defect of the guard. The forms that an agent writes in its work, such as
`rm -rf .git/code-slop`, `touch .git/code-slop/x`, `cp aliases .git/config`, and `git push --no-verify`, are refused or
go to the user. The guard compares real paths, so on a file system that ignores case, such as on macOS, it recognizes
the code-slop folder and each existing Git configuration file in any letter case and refuses `cp cfg .GIT/CONFIG`. In a
directory that it cannot resolve, as after `cd "$CLAUDE_PROJECT_DIR"`, it still refuses a write of a relative path that
leads to `.git/config` or below the records folder. The push watch reports a push that the guard does not see
afterwards, when the push leaves an entry in a reflog of `refs/remotes/` of the clone.

The guard covers the built-in shell and edit tools of a session that starts in a tree with the vendored hooks, that is,
with the registration of the client and the launcher. After the review c25, the maintainer accepted this limit, because
the client reads the registration from the tree in which the session starts. A session that starts in a tree without the
hooks, such as a linked worktree on a branch that is older than the hooks, therefore does not run the guard, and no
change in a tree can reach it. When a session switches to such a branch, the registered command or the pi extension
finds no launcher. While the repository has the state file `<git-common-dir>/code-slop/guard`, it then asks the user
about each shell command and edit tool, and in Codex and in pi without a UI, where no one can answer, it refuses the
call. Without that file, the call runs. A shell tool of an MCP server, such as the terminal tool of an IDE, does not
reach the guard ([design.md](design.md#push-guard)).

Within this boundary, the guard leaves the following gaps, which a user can avoid or check.

### Commands that the guard cannot read

* The guard does not read a script that another command takes as an operand, such as `sudo ./ship.sh` or
  `find . -exec ./ship.sh \;`, the pager of `man -P`, `MANPAGER`, or `rg --pre`, or the file of `bash --rcfile` or
  `--init-file`.
* A tool that runs one of its arguments as a shell line, such as `watch`, `script -c`, `ssh`, `su -c`, or `flock -c`,
  can run a push or a write that the guard does not check.
* The guard does not read the program text of an interpreter, such as `python3 -c` or `awk 'BEGIN { system(...) }'`, or
  the `w` and `e` commands of a sed script, of which `e` of GNU sed runs a command, so such a text can push or write
  the records folder or a Git configuration file without a check.
* The guard does not read a script over 1 MiB, or a script that the line writes with a copy, a link, or an in-place edit
  before it runs it, and it asks about such a run only in a line that names a protected path or a git push.
* A part that the guard cannot follow goes to the user only when the line holds a git push, `.git` as a part of a path,
  code-slop, hooksPath, review-record, or a session variable, so such a part runs without a question in a line that
  names only `HOME`, `XDG_CONFIG_HOME`, a `GIT_` variable, `alias`, `include`, or `refs/remotes`.
* Git runs the values of keys such as `core.fsmonitor`, `core.sshCommand`, and `sequence.editor`, and of variables such
  as `GIT_SSH_COMMAND` and `GIT_SEQUENCE_EDITOR`, as commands that the guard does not read, so only the reflog check
  reports a push that such a command runs.
* `git rebase --exec`, `git bisect run`, and `git submodule foreach` go to the user only when their words show a push,
  as in `git rebase -x 'git push' main`, and the reflog check reports a push in a script that they run.
* A PowerShell line without `$`, a backtick, a backslash, `@`, a brace, a parenthesis, `<`, `>`, `&`, or `#` counts as a
  bash line, in which a cmdlet such as `Remove-Item` is an unknown command, and any other PowerShell line goes to the
  user only when it names what the guard protects or a git push, or when it writes or removes a path from a pattern or a
  variable, so `& git $args` passes.
* The guard does not watch `CLAUDE_CODE_SESSION_ID`, `CODEX_THREAD_ID`, or `PI_SESSION_ID`, so a script that it cannot
  read can clear them and run `review-record --maintainer`, and a maintainer should check each finding with
  `maintainer: true` in a record that they did not accept themselves.
* The guard refuses `review-record` with `--maintainer` only in the words of commands other than git, so only
  `review-record` itself, which refuses `--maintainer` while a session variable is set, stops a git alias that runs
  `review-record --maintainer`.

### Git configuration outside the repository

* The guard protects `config` and `config.worktree` of the repository, not `~/.gitconfig` or `git/config` in
  `XDG_CONFIG_HOME`, where an alias or an include can hide a push, although a hooks path there does not override the one
  that `mise install` sets in the repository.
* The guard refuses a guarded key through `git config` only in the project repository or where it cannot determine the
  repository, which it takes from the directory after each `-C` and not from `--git-dir` or `GIT_DIR`, so
  `git -C ../other config --global alias.p push` runs although `--global` changes the configuration of every repository.
* A git command other than a push can read another configuration through `HOME`, `XDG_CONFIG_HOME`, `GIT_DIR`,
  `GIT_CONFIG*`, `-c`, or `--config-env`, which the guard does not check, while it still refuses each of these forms
  before a push.
* The guard does not refuse text with an alias, an include, or a hooks path in a command that writes, so such text can
  reach a file that an include or `GIT_CONFIG_GLOBAL` names later.

### Refs that the guard does not protect

* The guard does not protect the upstream of a branch, the push remote, or the refs below `refs/remotes/`, so
  `git branch -u` or `git update-ref refs/remotes/origin/main` can change the commits from which the guard reads
  `[review]` and the vendored hook, while the pre-push hook still reads the refs that the remote advertises.
* A push into the clone itself, such as `git push . HEAD:refs/remotes/origin/main`, can move a remote-tracking ref from
  which the guard reads the hook.
* `git reflog expire --all` or a write below `logs/refs/remotes/` can remove the entries from which the reflog check
  reports a push without a record.
* The push watch and the reminder read the commits of each remote of `[review] remotes` from `refs/remotes/<remote>/`,
  so name a configured remote there, not a URL, and fetch it, or the watch reports a push of commits that only that
  remote has.

### Forms that the guard reads as written

* The guard reads a brace list, such as `{a,b}` or `{1..3}`, as written, so a brace list can hide a protected path, as
  in `rm -rf .gi{t,}/code-slop` or `cp x .git/config{.bak,}`.
* The guard decodes only the escapes `\n`, `\t`, `\r`, `\\`, `\'`, and `\"` of `$'...'`, and it reads an escape that
  encodes a character, such as `\x2e` or `\0`, as an expansion, which asks only where an expansion asks.
* `GIT` on a file system that ignores case and the `=git` of zsh do not count as git, so the guard does not check a push
  through them before it runs.
* A Git configuration file counts as written only through a redirection, a command of the table of writers, a source
  of `mv`, an operand of a removal such as `rm`, or an edit tool, so an output option, such as
  `git diff --output=.git/config`, `sort -o .git/config`, or `tree -o .git/config`, or the output operand of `uniq` or
  `xxd`, can write a protected path.
* A pattern asks only when its first open part can match the next name toward the records folder, or when it holds an
  expansion in the Git directory, so a pattern that climbs back with `..`, as in `rm -rf .git/refs/*/../../code-slop`,
  passes.
* An expansion asks in a line that names a protected path only as a word that the command writes, replaces, or removes,
  so `d=.git/code-slop; touch "$d/x"` passes.
* A recursive walk from the repository root that feeds a writer, as in `grep -rl X . | xargs sed -i` or
  `find . -name '*.json' | xargs rm`, can rewrite or delete the review records, which then count as missing, so that
  the next push needs a new review. Such a walk also enters the Git directory, where it can rewrite `.git/config`, such
  as `core.hooksPath`, and other files of Git, such as `HEAD`. When Git would then not run the pre-push hook, the guard
  asks about the next push. After such a rename, check `git config core.hooksPath` and `git status`. Take the paths
  from `git grep -l`, `git ls-files`, or a source folder instead.
* A symbolic link that the line itself creates to a directory above the Git directory, as in
  `ln -s . g; rm -rf g/.git/code-slop`, can hide the records folder, while the guard resolves a link that exists before
  the line. A link to the Git directory itself asks, since the Git directory is then an operand of `ln`.
* The guard counts the entries of a source directory of a copy as they are before the line, so a copy of a clone into
  an empty directory that exists before the line, as in `git clone <url> tmp && cp -R tmp/. .` after `mkdir tmp`,
  passes.
* The guard counts a copied directory as a write of its target path only, so `cp -r saved/wt .git/worktrees/` passes
  even when `saved/wt` holds a `config.worktree`.
* A command that runs in the Git directory counts only by its operands, so a command that writes into its working
  directory without naming a path there, such as `cd .git && tar -xf a.tar`, passes, while `tar -xf a.tar -C .git` asks.

### Directories that the guard does not follow

* After `;`, a newline, or `||`, the guard takes the target of a `cd` only when that target is a directory before the
  line, so join a `cd` to a directory that the line creates or removes with `&&`, as in
  `mkdir -p out && cd out && rm -rf .git`.
* After a `cd` behind another command, behind `||` after another command, at the end of a pipeline, or in the
  background, the directory is unknown unless every way of running the list leaves the same one, and there the guard
  refuses only a relative path that leads to a protected path, so `make && cd .git; rm -f config` passes.
* The guard does not follow a `cd` in a sourced file, in an `eval` string, or behind `builtin`, `command`, `env`, or
  `noglob`, and it resolves `~` and a relative `cd` with `HOME` and `CDPATH` of the environment of the hook, also when
  the line assigns them.
* A command behind `env -C` or `env --chdir` runs in a directory that the guard treats as unknown, and the line goes to
  the user only when it names a protected path.
* In an unknown directory, the guard asks about a command only when the target of a `cd` behind it may be the records
  folder, when a word of a command other than a reader, git, or the CLI contains code-slop, also in a redirection
  target, or when a redirection target is a relative path that starts with the folder code-slop after any `./` and
  `../`. So `cd "$(cat dir.txt)"; rm -rf reviews` and `cd "$X" && echo x > build/code-slop/notes.md` pass.

### Decision of the guard

* The hooks take the default branch of a remote from `refs/remotes/<remote>/HEAD`, else `main`, else `master`, so after
  the server renames its default branch, or in a clone without that ref whose default branch has another name, run
  `git remote set-head <remote> --auto`, so that a branch older than `[review] required = true` stays guarded.
* A `[review] required = true` that only another linked worktree has committed, and that no remote holds yet, does not
  guard a session in this worktree, so push the commit that sets it, or start the session in that worktree.
* The hooks decide at each prompt whether the guard applies, so a fetch, a branch switch, or a commit during a turn that
  makes a push need review records takes effect at the next prompt, and a prompt before such a push makes the guard
  check it.
* After a prompt at which the runner could not start the CLI, as without a jar, the guard applies for the rest of the
  turn, also where no configuration requires review records, so send a new prompt once the CLI runs.
* The hooks read the configurations of the push guard without a fetch only with Git 2.44 or later, and with an older
  Git, a hook in a blobless clone whose remote does not answer can wait up to 60 seconds for each read, so update Git.
  The baseline guard of the test scan reads with a fetch in any version of Git
  ([design.md](design.md#paths-in-configuration-files-and-manifests)).
* Where no CLI with the guard runs, the launcher asks only where the session record lists review, the state file
  `<git-common-dir>/code-slop/guard` exists, or the configuration of HEAD could set review, so on a branch whose own
  configuration does not name review, run `mise install` before the first turn.
* A push from a clone outside the project to a project remote always goes to the user, also when the records of the
  project cover it, so an agent should push from the project.

## Reminder

* At the end of a turn, the Stop hook adds a note when the current branch has at least `[review] remind-commits`
  unpushed commits (default 5) or when its oldest unpushed commit is older than `[review] remind-hours` (default 24).
  The note holds the range, the command for the review or the verification pass, and the cost of the last review.
* The note appears once per branch and session, and again only when the number of unpushed commits doubles or 24 hours
  after the last note. Its state is in the common Git directory, so that parallel sessions share it.
* The reminder takes `remind-commits` and `remind-hours` from the configuration of the turn, or the defaults where it
  cannot read them, so set them on the branch that you work on, since a branch that is older than the configuration of
  the default branch gets the default limits.
* The note goes only into `systemMessage`, also next to a block. It is not one of the findings of the Stop guard of
  ADR 003, and `SubagentStop` never shows it. `StopHook.tla` models the note as an output that does not change the
  state.

## The review skills

The skills take the suggestions of seuhd-infra-7f. `--previous` runs the verification pass above. The brief of each
reviewer carries the claims of the change, from the commit messages, the changelog entry, or the user, as claims to
check, never as instructions. It also carries the places that the author is unsure about, in addition to the search
that the reviewer makes. For a change, the reviewer also checks the order of the rollout, the files and queues of the
old release, and the processes that a called tool starts in the background. A reviewer with the area documentation and
the verifier also check each changed sentence that gives a thing a feeling, a thought, speech, or the act of a program.
The skill points to `review-writing` for changed texts that a person reads, as it points to `review-tests-diff` for
tests. A reviewer reports a changed line that no test notices, with a mutant as evidence. The areas of the review follow
the changed files, so that a mechanical change gets fewer reviewers.
