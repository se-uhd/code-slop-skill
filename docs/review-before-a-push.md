# The decision of ADR 016 in detail

These are the parts of the decision of [ADR 016](adr/016-adversarial-review-before-a-push.md), which the record keeps
apart to stay within the limit of its length.
[design.md](design.md#review-records-and-the-check-of-a-push) describes the implementation.

## Record

* `adversarial-review-diff` ends with `code-slop review-record --root <repository>`, the one write of the skill into
  the repository. It writes the record and a copy of the report to
  `<git-common-dir>/code-slop/reviews/<base tree>-<head tree>/`, outside the worktree, so that `gradle clean`, `git
  clean`, and the next review keep them.
* The record holds the base commit and tree, the head commit and tree (the tree of the working tree for a review of
  uncommitted changes), the findings of section 3 of the report with their ids, severity, files, and lines, and the
  cost.
* The hooks witness the review: they record each start and end of a subagent (`Agent`, `SubagentStop`) with the hash
  of its brief, its result, its time, and, where the client passes it, its usage. A subagent belongs to the review when
  its brief is a brief of `references/briefs.md` with the line of the run of the review: the run ID, which is new for
  each run, and the range, with the tree of the working tree for a review of uncommitted changes.
* Each kind of review needs its own subagents, and the record holds the kind: a full review needs a reviewer for each
  area of the changed files and at least one disprover, a short review one reviewer and one disprover, and a
  verification pass one subagent. A review in one subagent in all roles, as the rev3 reviews of code-slop ran, counts
  as a short review.
* `review-record` refuses a report whose findings differ from those that the disprovers confirmed in their results, by
  their IDs and severities, or whose states differ from those of the verifier, and a report without the subagents of
  its kind. It takes the cost from these events, not from the agent.
* Only Claude Code witnesses a review. Codex sends the brief of a subagent encrypted, and pi passes no result of a
  subagent to its extension, so a record of Codex or pi, also of a review with subagents, is `unwitnessed`. The check
  names such a record at each push, and `[review] witnessed = true` refuses it. Missing events in Claude Code make no
  record.

## Findings and the fix round

* A finding starts as `open`. A verification pass closes it: `adversarial-review-diff --previous <record>` gives each
  open finding and the diff from the reviewed head tree to the new tree to one subagent. The subagent reruns the
  reproduction of each finding on the new tree, states each as `closed`, `closed in part`, or `open`, and reviews the
  changed lines for new defects. Its result is a new record from the old head tree to the new one. A record has at most
  one verification pass, so that a second pass cannot override the verdicts of the first; the next pass starts from the
  record of the last one. A changed record or a ref of a deleted one stops each pass until it is restored or removed,
  since it can be such a pass.
* A full review is needed again only when the fix changes a production file that no open finding names, or when the
  tests, the test data, and the production files of the fixes since the last full review of the branch have more than
  `[review] verify-lines` changed lines (default 200). The changelog and the files in `docs/` count as part of the fix
  without their lines.
* A finding that the author does not fix gets `accepted` with a reason. The verification pass judges the reason, and an
  acceptance that it does not confirm needs the maintainer, as the maintainer decided on 2026-12-05:
  `review-record --accepted` then needs the option `--maintainer`, and the record states that the maintainer accepted
  the finding. Claude Code chose a terminal outside the session of an agent as the place of that command, so that no
  agent can run it. `review-record` refuses the option in a session of Claude Code, Codex, or pi, and the guard of the
  agent refuses a shell command that holds `review-record` with `--maintainer`, also in a script file that it can
  read, and a command that changes the variables by which `review-record` tells a session from a terminal.
* The last record of a chain gives the state of each finding, and the last record that states a finding decides it, so
  that a verification pass can open a closed finding again.

## Check

* A record holds the tree of each commit of its range as a node, with the findings of its lines, so that a prefix of
  a reviewed range and a cherry-pick of one reviewed commit stay covered.
* `code-slop check-review` passes for a pushed range from the remote commit to the local commit when a chain of
  records leads from the tree of the remote commit to the tree of the local commit, each pushed commit has a tree of
  the chain, and no finding on the way is open. Exempt changes of the tree are links of the chain as well. A pushed
  commit with a tree that no review saw, such as a secret that one commit adds and the next removes, is not covered. A
  finding blocks the trees from its own commit up to the head of the record that closed it, so that a push of the
  commit of a defect also pushes the commit of its fix. A tree with an open finding stays uncovered for every record
  until a verification pass of that record closes the finding, so that a second review of the same range does not
  override it.
* A review of the working tree records the tree of the tracked and the staged files, and it lists the untracked files
  that it read, so that the check compares without them.
* Each record keeps a local ref `refs/code-slop/reviews/<id>` to its head, so that `git gc` keeps the objects that the
  rebase rule and the verification pass need. The guard refuses a push of `refs/code-slop/` and `--mirror`.
* A rebase of a reviewed change onto a new base counts as covered when `git merge-tree --write-tree --merge-base
  <reviewed base> <new base> <reviewed head>` gives the pushed tree, so that no conflict was resolved. The rule takes
  the base of the first and the head of the last record of a chain. The check names the new base as not reviewed
  together with the change.
* Merges, empty commits, squashes, and splits need no rule of their own, because the check compares trees.
* The remote commit comes from the `pre-push` hook. The range starts at the remote commit and at the default branch
  that the remote of the push advertises, not at the local remote-tracking refs, which a command can move, and not at
  the other refs of the remote, which a push without a review can have moved. Another remote counts only when `[review]
  remotes` names it, such as the origin of a mirror. The first push of a repository starts at the empty tree, so a
  review of the whole repository covers it. When the clone lacks one of these commits, the check asks for `git fetch`.
* The check reads `[review]` and the pin of code-slop from the remote commit and from the default branch that the remote
  of the push advertises, and it takes the stricter rules and the pin with the stricter check of both, so that neither a
  pushed commit nor an old ref changes the rules of a push. The first push of a repository, to a remote without refs,
  reads them from the first commit that sets `[review]`. The guard reads them from the upstream commit of the branch,
  not from HEAD.
* The output names each part of the range without coverage, the command of the review or of the verification pass, and
  the cost of the records of the push.

## Exempt changes

* A change of the tree is exempt when each of its changes is one that the update of a consumer makes: a vendored file
  whose content `vendor --check` of the jar pinned at the remote commit accepts, a later version and its checksum in
  the line of the pin of code-slop in a mise configuration, and later versions of the components of code-slop in
  `gradle/verification-metadata.xml`. The rest of the line of the pin stays as it is, so that the URL stays the one of
  the releases of code-slop, and `mise install` checks the jar against the checksum. In the verification metadata, the
  check compares the XML nodes and not the lines, and the rest of the file stays equal (see `docs/design.md`).
* `[review] exempt` adds paths with an optional pattern of lines, such as the version in `gradle.properties` without
  the other lines of that file.
* A change of `[review]`, of `vendor.tsv`, or of a Git hook is never exempt.
* A range below `[review] short-lines` changed lines (default 30), without its exempt changes and with the untracked
  files of a review of the working tree, gets a short review. The limit holds over the chain
  since the last full review of the branch, so that many small pushes do not cost less than one batch, and the check
  of a push applies it again, whatever the order of the records. A verification pass without open findings counts as a
  short review.

## Hooks

* With `[review] required = true`, `code-slop vendor` copies a `pre-push` hook into `[hook] git-hooks-path`, and
  `vendor --check` requires the `postinstall` of mise that sets `core.hooksPath`, so that `mise install` turns the hook
  on. In a repository with its own `pre-push`, that hook must call the copy `code-slop-pre-push` that `vendor` writes
  next to it, and without `required` the copy exits 0. code-slop itself adds `.githooks/pre-push` by hand, and it runs
  `check-review` with the jar of a release, not with the jar of the working tree. It lets a push go unchecked only while
  the commits of the remote pin a release before the first one with `check-review`, and it stops a push when the clone
  lacks one of them.
* `vendor --check` reads the call of `code-slop-pre-push` in an own hook by its form. A command that runs the file by
  its path, through `exec`, or through `sh` or `bash` counts. A comment, a string, a call after an unconditional `exit`
  or `exec` of the script, and a call that `false &&` or `true ||` skips do not. The exit code of the call has to stop
  the push: The call is the last command of the script, runs through `exec`, is followed by `|| exit` with a status
  other than 0, or runs under `set -e` without `&&` or `||` after it, and it never runs in the background or in a
  pipeline. The check has these limits: A call in a branch or a function that never runs, such as `if false`, counts,
  a call at the end of a branch or a function counts as the last command, a call after an `exit` in a group or a
  subshell counts as dead, and a call through a variable or followed by `|| { ...; exit 1; }` does not count. Within
  the threat model of ADR 016, it guards against an own hook that leaves out the call or its exit code, not against one
  that skips it on purpose. `check-review` refuses a call without a line on its standard input, because Git gives
  `pre-push` a line for each pushed ref, so that an own hook that reads the input first, such as `git lfs pre-push`,
  does not let every push go unchecked. The note of `vendor` says to call `code-slop-pre-push` before such a command.
* The guard of the agent does not compute the range. It allows a push only in the form `git [-C <dir>] push <options>
  [<remote> <refspec>...]`, without `--no-verify`, `--mirror`, a ref of `refs/code-slop/`, an assignment of the
  environment, or another global option, and only while Git would run the vendored `pre-push`. It gives every other
  form of a push the prompt of the user. It refuses a command that writes `alias.*` or `core.hooksPath`, that writes
  `refs/remotes/` with `update-ref` or a fetch from a local path, and that writes below `<git-common-dir>/code-slop/`
  except through the CLI, also with the edit tools. It refuses with `permissionDecision: "deny"`, as `TextGuard` does.
* The shell launcher makes the cheap refusals with `grep` and starts the JVM only for a push. A push from a clone
  outside the project to a URL of a remote of the project is checked against the records of the project. After each
  shell command, the launcher checks that the hooks path and the content of `pre-push` of the worktree of the command
  are unchanged, and the hook names a change after which Git no longer runs the vendored hook.
* The check verifies the hash of each report and of its witness again at each push.
* After each shell command and at the end of a turn, the hook compares the pushes in the reflogs of `refs/remotes/*`
  with the records and names each push without coverage to the user, as a check of what the guard missed. It keeps
  each such note until an output gives it to the user, and it reads the range of a push as `pre-push` reads it.

## Reminder

* At the end of a turn, the Stop hook adds a note when the current branch has at least `[review] remind-commits`
  unpushed commits (default 5) or when its oldest unpushed commit is older than `[review] remind-hours` (default 24).
  The note names the range, the command of the review or of the verification pass, and the cost of the last review.
* It appears once per branch and session, and again only when the count of unpushed commits doubles or 24 hours after
  the last note. The state is in the common Git directory, so that parallel sessions share it.
* The note goes only into `systemMessage`, also next to a block. It is not part of the findings of the Stop guard of
  ADR 003, and `SubagentStop` never shows it. `StopHook.tla` gets the note as an output that changes no state.

## The review skills

The skills take the suggestions of seuhd-infra-7f. `--previous` is the verification pass above. The brief of each
reviewer gets the claims of the change (from the commit messages, the changelog entry, or the user) as claims to check,
never as instructions, and the places that the author is unsure about, in addition to the own search of the reviewer.
The brief of a change names the order of the rollout, the files and queues of the old release, and the processes
that a called tool starts in the background. It also names each changed sentence that gives a thing a feeling, a
thought, speech, or the act of a program. The skill names `review-writing` for changed texts that a person reads, as
it names `review-tests-diff` for tests, and a reviewer reports a changed line that no test notices with a mutant as
evidence. The areas of the review follow the changed files, so that a mechanical change gets fewer reviewers.

