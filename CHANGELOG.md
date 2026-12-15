# Changelog

Notable changes to code-slop. The project uses CalVer with a revision counter per month (`YYYY-MM_revN`), as described
in the README. Every release is also a Git tag.

## [Unreleased]

## [2026-12_rev5] - 2026-12-15

### Added

- With `[review] required = true`, the push guard also checks the Claude Code tools `PowerShell`, `Monitor`, and
  `NotebookEdit`, and a commit through `PowerShell` or `Monitor` reaches the check of commits.
- In a worktree without the launcher, as on a branch from before code-slop, the hooks and the pi extension exit 0, but
  ask, or refuse in Codex, before a shell command or an edit tool while `<git-common-dir>/code-slop/guard` exists.
- `vendor` notes each hook registration that `.claude/settings.json` or `.codex/hooks.json` lacks, with the lines that
  `vendor --check` reports, and `docs/release.md`, "Update a consumer", has a step for them.
- `scripts/pit-lines.sh` runs PIT over the mutants on the lines that a change adds or modifies, with the PIT filter
  `CHANGEDLINES` of the new subproject `pit-lines`, and it must pass with 90% before a pull request (ADR 021).

### Changed

- `vendor --check` requires the commands and matchers of the templates (`docs/consumers.md`), so replace each
  registration of `"$CLAUDE_PROJECT_DIR"/.claude/hooks/code-slop-hook.sh` with the command of the template.
- `vendor --check` accepts the call of `code-slop-pre-push` in a repository's own `pre-push` hook only after
  `#!/bin/sh`, `#!/bin/bash`, `#!/usr/bin/env sh`, or `#!/usr/bin/env bash` and an optional `set -e` or `set -eu`.
- The call must then be `exec <copy> "$@"`, `<copy> "$@" || exit 1`, `<copy> "$@"` alone after `set -e` or at the end,
  or the form with `refs=$(cat)` in `docs/review-before-a-push.md`, "Hooks".
- Without `[review] required = true`, `vendor` keeps `code-slop-pre-push` as a hook that exits 0 for as long as the
  repository's own hook names it, so a call through a variable, `bash -c`, or `eval` finds the file.
- The skills and `mutation-run.sh` of the shell sampler start the CLI through the runner `code-slop.sh` at a path that
  `vendor` writes relative to each copy, so `vendor` refuses `[vendor] runner = ""`.
- The status message of the Codex hook before a shell command is `Checking the shell command`.
- With `[review] required = true`, the launcher hands every shell command and edit tool to `code-slop hook --guard`
  instead of refusing commands itself with `grep` and `awk`, and a shell command takes 0.3 to 0.6 s longer.
- Without a CLI with the guard, the launcher asks about every shell command and edit tool where review could apply, and
  `code-slop hook` runs the guard also for the launcher of an earlier release.
- The prompt decides once for the turn whether the guard applies, and every hook of the turn reads that decision, so a
  fetch, a branch switch, or a commit takes effect at the next prompt.
- A turn is one without the guard only where its prompt wrote `session-<id>.unguarded`, so neither a change of the
  session record nor a prompt at which the runner could not start the CLI turns the guard off.
- The guard, the push watch, the reminder, `review-record`, and the witness also apply where the default branch of a
  remote, the first of `HEAD`, `main`, and `master`, requires review records.
- The hooks read the configurations of the push guard without a fetch, also with a quoted key such as `['review']`, and
  one that Git cannot read, that is not TOML, or with a wrong type in `required` requires records and fails the check.
- The guard refuses a write of `.git/config` or `config.worktree` by a redirection, a writer, `mv`, `rm`, or an edit
  tool, and a write below the code-slop folder, also through `--output=` or `rm -rf .git`, by real paths.
- The guard refuses `git config` writes of `alias.*`, `include*`, or `core.hooksPath` only in the project repository or
  an unknown one, and `review-record` with `--maintainer` only in the words of commands other than git.
- `review-record` refuses `--maintainer` also while a session variable is set to an empty value.
- The guard asks about a pattern, an expansion, a `find`, or an `rsync --delete` that can reach the code-slop folder, as
  in `rm -rf .git/*`, and about the Git directory as an operand of a writer, as in `tar -xf a.tar -C .git`.
- The guard asks about a copy of the entries of a directory that it cannot list, such as a clone that the line creates,
  into the Git directory or a directory above it, as in `git clone <url> tmp && cp -R tmp/. .`.
- A part of a line that the guard cannot follow, such as `eval "$x"`, a script over 1 MiB, or a PowerShell line that
  bash splits otherwise, goes to the user when the line holds a git push or a name such as `.git`.
- A line beyond a limit of the parser, such as 20 s of checks, and a line on which the guard fails go to the user, and
  where the guard asks about a line, a post in the line still gets the check of its text.
- Commands such as `make push`, `docker push`, `rm -f "$tmp"`, `rm -f .git/*.lock`, `cp .git/config /tmp/config.bak`,
  and the commands of the skills through the runner run without a question (`docs/design.md`, "Push guard").
- A move into a directory above the Git directory, such as `mv build/app.jar .`, runs without a question.
- A push from a clone outside the project to a project remote always goes to the user, and the guard no longer fetches
  the pushed commits into the project to check them against the records.
- A push also goes to the user while the vendored runner differs from the commit of the remote, and the guard names a
  missing hook, or `git config core.hooksPath <folder>` where Git looks for the hooks elsewhere.
- The push watch, its note on a change of the hooks, and the reminder apply where the prompt decided that the guard
  applies, and the reminder holds the review command for a branch older than `[review] required = true`.
- `rules/ai-slop/` holds the rules of ai-slop-skill 2026-12_rev5 (commit bf7ae6f), and both subsets, `ste` and
  `general`, include `G.mark-requirements`, which requires a modal verb or an imperative for a requirement.
- `plain-negation` finds *no* on the object of a verb, as in `shows no evidence`, and `no-personification` reports a
  text as the subject of a verb of speech, such as `say`, but no longer a program.
- Rule titles in the catalogs `writing`, `review`, `comments`, `commits`, and `markdown` are imperatives, such as
  `Keep a doc comment short`, and the title follows the rule key in a finding of a writing rule.
- Each requirement in the catalogs, `AGENTS.md`, the README, the skills, and the documents has a modal verb or an
  imperative, and these texts and the messages use plain wording.
- `no-worth-noting-phrases` and `no-filler-in-comments` no longer report `notably` and `crucially`, and the pattern for
  `navigate` matches only a figurative phrase, such as `navigate the challenges`.
- In `adversarial-review-diff`, only a reviewer with the area documentation and the verifier check each changed sentence
  that gives a thing a feeling, a thought, speech, or the act of a program.
- With the review skills, `review-tests`, and the READMEs of Stryker, Gremlins, and PIT, the agent adds a mutation tool
  only after the user agrees, and otherwise skips the mutation step with the reason in its report.
- The brief of a reviewer no longer limits the questions to five, and Rule 1 of the adversarial review covers
  `review-record --plan` and `review-record`, which write into the Git directory.
- The section "Threat model" of `docs/review-before-a-push.md` holds the gaps of the guard and the kinds of commands
  that only an agent that attacks the check builds, which the guard does not have to stop.
- The build uses detekt 2.0.0-alpha.7 and PMD 7.30.0, `mise.toml` pins node 26.14.0 and shellcheck 0.12.0, and the
  workflows use jdx/mise-action 5.4.0.
- CI runs PIT over every class once a week instead of each night (`pitest.yml`), and a release no longer waits for PIT.

### Removed

- The guard no longer refuses a change of `CLAUDE_CODE_SESSION_ID`, `CODEX_THREAD_ID`, or `PI_SESSION_ID`, so
  `env -i PATH=/usr/bin make test` runs without a question.
- Before a git command other than a push, the guard no longer checks `HOME`, `XDG_CONFIG_HOME`, `GIT_DIR`,
  `GIT_CONFIG*`, `-c`, `--config-env`, or an editor or pager variable, which `PushGuard` still refuses before a push.
- `git rebase --exec`, `git bisect run`, `git submodule foreach`, and `git difftool -x` go to the user only when their
  words show a push, as in `git rebase -x 'git push' main`.
- Configuration text, such as a section header `[alias]` or `hooksPath =`, in a command that writes is no longer
  refused, so a test fixture or a document with such text can be written.
- The guard no longer protects the upstream, the push remote, and the remote-tracking refs, so
  `git branch -u origin/main`, a fetch from a local path, and a push into `refs/remotes/` run.
- The guard no longer reads the file of `--rcfile` or `--init-file` of a shell.
- The PIT jobs of `build.yml` and `release.yml`, the mode `changed` of `scripts/pit-job.sh`, and the lists of classes
  without a mutant, the commit, and the `mise.toml` that the full runs of PIT kept for that mode.

### Fixed

- In pi without a UI, the push guard refuses a call that it would ask about, as for Codex, instead of letting it run
  with a note, and the text guard gives a note.
- `check-review` and the guard name the URL of a remote without its user information, such as a token, in their notes
  and in the question about a push from another clone.
- `check-review` stops with a note when `git ls-remote` fails, where it took the remote as one without refs and read
  `[review]` from the first pushed commit with the table. It runs `git ls-remote` once for each remote.
- The prompt reads the configuration of HEAD once and without a fetch, also for the baseline of the test scan.
- `required = "true"` no longer stops the hook after a shell command, at an `Agent` call, or at the end of a turn, and
  `replies = 1` at a prompt turns off only its own check.
- The push watch names a push without a review record also with reftable refs, and the answers of the launcher stay
  valid JSON for a path with a quote or a backslash.
- `no-passive-without-actor` no longer reports a compound adjective after a form of *be*, such as `must be read-only`.
- `review-record` reads the places of a record back in the form in which it stores them, so a record with code in its
  `Files:` line, also one of 2026-12_rev4, no longer counts as changed.
- When the hook cannot read a text that a call posts, its refusal and its question hold the plain form, such as
  `gh pr comment <n> --body-file <file>`, in place of the exemption comment.
- `adversarial-review-diff` puts its additions to a brief at the end of "What counts as a finding", where the witness
  recognizes the brief, and `review-tests-diff` skips `scan-tests` when no test file changed.
- `review-comments`, `review-writing`, and `review-tests` run the tools of the repository in a scratch copy of the
  working tree, and the description of `review-comments` has fewer than 1,024 characters.
- The README holds the four places of the configuration, of which a repository must have at most one, and the texts on
  `[review]` in `docs/checks.md` and on the catalogs in `review-writing` match the code.
- The scanner and the shell sampler resolve the paths of `load`, `source`, and `.` as bash does, also after `--`, with a
  substitution such as `$(dirname "$0")`, an empty segment, quotes, or a line continuation.
- A path that starts with the test directory, such as `$BATS_TEST_DIRNAME` or `${BASH_SOURCE%/*}`, resolves from the
  directory of the loading file, and an expansion matches a folder with a leading dot only on the path of that file.
- The scanner and `change-weakens-test` skip the paths that `vendor` writes and no longer follow a symbolic link, and
  the scanner skips a loaded file that matches `[tests] exclude` or a generated file, such as `dist/fake.js`.
- Every rule reads a command as the shell does, such as after a redirection or with an array that holds a blank, and the
  Bats rules find a command behind a wrapper or in a substitution over several lines.
- `ignored-check-status` decides by where the exit status of a check goes, so it no longer reports the condition of an
  `if` or `! grep -q x || false`, and it reports a check that ends a subshell before the end of the test.
- The scan no longer crashes on a file that ends in a backslash, overflows the stack on thousands of nested unquoted
  `$(`, or hangs on a path with many expansions, and reads the whole last command of a file without a final line feed.
- `change-weakens-test` reads a changed test or build file up to the size limit of the scan, and after a commit with a
  file over the limit, the hook names the limit and `[tests] exclude`.
- `check-review` and the `pre-push` hook no longer fail on a `[vendor] skills-dir` that `vendor` refuses, and with such
  a table they do not exempt a change to the copies of `vendor`.
- The runner starts a jar from a folder in `CODE_SLOP_JAR` through a hard link of its own (`docs/consumers.md`), and its
  note for a value without a jar holds only the advice to put a jar there or to point the variable to one.
- In a checkout of code-slop, `mise install` builds the jar of the hooks, `installJar` replaces the jar in one move, and
  `.githooks/pre-push` stops a push while the runner differs from HEAD.
- `pit-job.sh merge` keeps the report of a PIT group with one shard again, as before 2026-12-08.
- In a scan, the scanner, the search for loaded files, and the index of test functions use one lexed file per path, and
  the rules use its shell commands.
- A scan of a Bats file of 50,000 lines of `run` and a check takes 0.7 s of CPU, against 1.6 s with 2026-12_rev4.

## [2026-12_rev4] - 2026-12-08

### Added

- The rules `system-test-checks-back-door` and `system-test-calls-back-door` find a Kotlin system test that checks a
  result or runs its action through a component of the application or the database instead of a request.
- The rules `unit-test-starts-infrastructure` and `integration-test-mocks-subject` find a unit test that starts the
  application, a container, or a database, and an integration test that mocks the component it is named after.
- The convention `controller-test-mocks-services` finds a controller unit test with mocked services when
  `[tests] conventions` lists it.
- `[tests] conventions` turns on the rules of a test convention, and the field `judgment` of a rule lists the cases
  that its detector leaves to a review.
- A scan fails on an unknown key in `[tests]`, and on `enabled = true` for a convention rule that
  `[tests] conventions` does not list.
- The writing rule `no-deferred-work` finds each passage of a reply or a report that names a later time or open work,
  such as `I'll fix that in a later PR` or the items under `Next steps:` (ADR 018).
- With `[session] deferred-work = true`, the hooks ask the agent once about each finding of `no-deferred-work` before
  a report goes back or a turn ends, within `stop-blocks` (ADR 019), and not again after an answer with a reason.
- code-slop turns on `deferred-work` for itself and registers its hooks with `--session` in `.claude/settings.json`.
- `TextGuard` lets a report through with a note when only the lines without blocking findings changed, such as a report
  that adds the answer to the question.
- When the launcher with `--session` blocks at the end of a run, the pi extension continues the run.
- The heuristic writing rule `plain-negation` (`G.no-plus-noun` of ai-slop) finds each `no` before a noun phrase after
  a verb such as `has` or `needs`, after `there is`, or after `with`, as in `has no effect on`, for the review skills.
- `review-record` records an adversarial review with its trees, findings, cost, and witnessed subagents, and
  `check-review` refuses a push with changes that no chain of records covers (ADR 016).
- `check-review` does not require a record for a change made only of copies of `vendor`, later pins of code-slop,
  and the paths and lines of `[review] exempt`, and a review leaves such changes out.
- With `[review] required = true`, `vendor` writes the Git hook `pre-push`, and `vendor --check` requires the mise
  `postinstall` that turns it on and the hooks for `Agent`, `SubagentStop`, and `PreToolUse`.
- With `[review] required = true`, `vendor` writes `code-slop-pre-push` next to a repository's own `pre-push` hook,
  and `vendor --check` fails when that hook does not run it as a command.
- `adversarial-review-diff --previous <record>` runs the verification pass of a fix round. The skill ends with
  `review-record` and chooses a full or a short review and its reviewers by the changed files.
- With `[review] required = true`, the hooks check each push before the shell command runs (the push guard).
  A push from a clone outside the project to a remote of the project is checked against the project's review records.
- With `[review] required = true`, the launcher refuses `review-record --maintainer`, and writing `alias.*`,
  `core.hooksPath`, or an include of the Git configuration, and writing below `<git-common-dir>/code-slop/`.
- After each shell command and at the end of a turn, the hooks report a changed Git hook and each push that no review
  record covers.
- At the end of a turn, the Stop hook notes unpushed commits once there are `[review] remind-commits` of them
  or the oldest is older than `remind-hours`.
- When it checks posts, the hook follows a script that runs through `sh`, `source`, `.`, a path with a shebang, or a
  redirection of standard input, also into `sh -s` with arguments, `sh -`, or `sh -euo pipefail` without a script.
- `mutation --tool pit --list-shard --shard <index>/<count>` prints the classes of one shard of a group, split by
  their cost in a PIT report, and `--targets --shard` prints the chosen classes of that shard (ADR 011).

### Changed

- `no-personification` checks every kind of text with the new detector `subjects`, which finds the head noun of the
  subject of a verb, also across an of-phrase, an adverb, a modal verb, or a negation.
- `no-personification` reports only the nouns in its lists of things, acts, programs, and texts, and a repository adds
  nouns with `[writing] things`, `acts`, `programs`, and `texts`. The rule no longer reports candidates.
- A repository, a document, a file, a folder, a catalog, a configuration, a rule, or a skill as a subject, and the verbs
  `fix` and `change`, no longer give a finding of `no-personification`.
- `adversarial-review-diff` flags each changed sentence that gives a thing a feeling, a thought, speech, or the act of a
  program.
- `rules/ai-slop/` holds the rules of ai-slop-skill 2026-12_rev1, in which the example of `G.no-prose-listicle` negates
  the verb ("The service does not offer an API with scoped access.").
- The report of an adversarial review gives each finding a heading `### F<n>.` with `Severity:`, `Files:`, and
  `Status:`. The briefs for a change include its claims, the rollout, and mutants as evidence.
- code-slop sets `[review] required = true`, and its `.githooks/pre-push` checks a push once the remote pins
  2026-12_rev4.
- The pi extension passes the calls of its `edit` and `write` tools to the launcher.
- The PIT jobs in CI run in 13 shards of about the same cost instead of 6 jobs. A full run took 89 minutes with the
  dependency job and should take about 36, and the shards take 10.5 to 33 minutes each.

### Fixed

- In pi, user input clears the last reply, so a turn without text no longer passes the reply of an earlier turn to
  the hook.
- The runner finds the repository without the `GIT_DIR` that Git sets in a linked worktree, so a commit or a push
  there runs the jar of the worktree instead of failing with a message that names the wrong cause.

## [2026-12_rev3] - 2026-12-05

### Added

- `short-comment-lines` of `check-comments` reports a line with a comment that exceeds `[comments] max-line-length`.
  Without the key, it reports nothing. code-slop sets 120 and also checks its TOML and YAML comments.
- `order-dependent-tests` in `node:test` reports a file that mocks the timers two or more times, because a reset leaves
  a pending timer in the queue and a late `clearTimeout` then removes a timer of a later test.

### Changed

- `order-dependent-tests` is now heuristic with a baseline, and its fix starts by stopping the code under test before a
  test double is reset.
- A value of the wrong type in `code-slop.toml`, such as `max-line-length = "120"`, now fails each check that reads
  the key with exit code 1 and a message that names the key. Before, the checks ignored such a value.

### Fixed

- A member named like a loop keyword, such as `Symbol.for(...)`, no longer counts as a loop, so `fixed-sleep` and the
  other rules that read loops no longer take the code after it for a loop body.
- `no-avoided-words-in-comments` reports a word in the second of two doc comments on consecutive lines at the line of
  that comment.

## [2026-12_rev2] - 2026-12-04

### Added

- `check-comments` and the writing rules read the comments of jq (`.jq` and a `jq` shebang, with doc comments at the
  start and above `def`) and of systemd units, and `check-messages` reads the jq functions `error` and `debug`.
- `boundary-from-production-constant` in Bats finds a test that reads a limit constant from a production script that
  it sources, such as `$((1000 + CACHE_SECONDS))` after `source "$SOURCE_DIR/mac/$1"`.
- `contract-has-doc-comment` checks shell code: Each function of a library, that is, a shell file without a shebang
  outside the tests, needs a doc comment. The rule is on by default in `[comments] rules`.
- The shell profile gives the reasons why `no-private-doc-comment`, `document-each-parameter`, and
  `short-generated-documentation` do not apply to a shell script.
- The test scanner reads the values in data files, such as tables and JSON, as production text when a production file
  or `[tests] data` names them, and `scan-tests --list-data` lists these files.
- The rule `data-row-without-test` and step 4 of the test reviews judge whether each row of such a data file has a test,
  and whether a stub repeats a row instead of reading the file.
- `check-comments` and `code-slop writing` read the comments of TOML, YAML, XML, Dockerfiles, shellcheckrc, and
  newsyslog.conf. `docs/checks.md` lists their names for `[comments] languages`.
- A language adapter can declare globs of file names, such as `Dockerfile`, which take precedence over the extension.
- The shell lexer finds jq, awk, perl, and sed programs in strings and here-documents, and the comment and writing
  checks read their comments with the profile of each language.
- Language adapters and comment profiles for awk (`.awk`), Perl (`.pl`, `.pm`), and sed (`.sed`).
- The test scanner compares shell tests with the strings in jq modules. It reads a jq call across continuation lines
  and across quotes and command substitutions that span lines.
- `always-passing-test` in Bats finds `jq -e` with a filter that compares a value with itself.
- `expected-from-code-under-test` is heuristic. In Bats, it reports as a candidate a check that computes its expected
  value with a function from a jq module that the filter loads with `include` or `import`.
- `code-slop mutation --tool shell-sampler --run` runs the shell sampler from the jar with seven jq operators, and
  `--targets --since <commit>` lists the scripts changed since that commit.

### Changed

- `review-tests` and `review-tests-diff` confirm a finding where the repository runs its tests, such as a test
  container, on a clone with its own Git directory.
- The shell and AppleScript examples of `comment-is-a-pointer` start with a line of code, because in these languages a
  comment at the start of a file is the doc comment of the file.
- In every language, `boundary-from-production-constant` treats a name that ends with a plural unit of time after
  another part, such as `CACHE_SECONDS` or `SHOW_DELAY_MS`, as a limit, as it treats `MAX` and `LIMIT`.
- `boundary-from-production-constant` reports a constant only where it is a boundary value. It skips an argument of a
  builder of an expected value, and reports an argument of an action only when a check follows the action.
- With `[writing] kinds = ["comment"]`, the writing rules also read the comments of the new formats and report, for
  example, a sentence of more than 35 words in `code-slop.toml`.
- The operators of the shell sampler mutate only shell code, never a string, a comment, an embedded program, or the
  inside of `[[ ]]` and `(( ))`. A run stops at a time limit.

### Fixed

- `ClientHooksTest` gives each hook its event from a file, so the test of the Codex hook outside a repository no longer
  fails when the hook exits before the test writes the event.
- The review skills write their reports to `build/code-slop/` with a `.gitignore` that ignores every file there, so no
  check of the repository reads a report.
- `check-messages` and the Bats detectors read a command after a `case` pattern, such as `usage) printf ... ;;`, and the
  string of a command inside a substitution, such as `log "$(printf ...)"`.
- `ignored-check-status` takes a check or a negation that ends a `case` clause at the end of a test or a function as the
  last command of the test or the function.
- A shell comment directly above a function that a test or another body defines is not a doc comment, so
  `comment-is-a-pointer` applies to it.
- The hook no longer reports the Git hooks as turned off when `core.hooksPath` names their directory in another form,
  such as an absolute path or a path with `~`, also in a linked worktree.
- `change-weakens-test` counts a call of a test function as the assertions in its body, also for a function from a file
  that a test loads, so a check moved into a helper such as `output_has` does not weaken the test.
- `always-passing-test` in Bats counts a call of a function from a loaded file that reads the status or the output of
  `run` as a read.
- A file that a Bats test loads with `load` or `source` is a support file of the tests, as a file that a TypeScript
  test imports is.
- `change-weakens-test` no longer counts a variable named `skip`, such as `skip=$(say skipped)`, as a Bats skip.
- The scanner checks a file that a test loads, such as `tests/helper.bash`, with the detectors and settings of the
  tests that load it, also when a command names it. `scan-tests --list` and the hooks list such a file too.
- `change-weakens-test` in Bats counts `run -N`, `run !`, and a `grep`, `cmp`, or `diff` at the start of a line as a
  check, but not a `grep` in a pipe or a command substitution.
- The Bats detectors no longer read a line of an awk, perl, sed, or jq program as a shell command, such as the
  `sleep 1` of a perl program that polls a lock.

## [2026-12_rev1] - 2026-12-03

### Added

- `[messages] commands` in `code-slop.toml` adds the commands of a repository, such as the shell function `log`, to
  each profile with commands. `check-messages` fails on an unknown key in `[messages]` or on a value of the wrong type.
- `[commit] subject = "plain"` accepts a subject without a type and a scope, as pi-mattermost writes them.
  The other keys of `[commit]` and the writing rules for commit messages still apply.
- `[messages] variables` lists variables that hold messages, such as the table `MESSAGES` of seuhd-infra, and
  `[messages] files` lists files in which every string literal is a message, such as `src/*/texts.ts` of pi-mattermost.
- The Bats detectors report `! cmd` in the middle of a test and `local out=$(cmd)` as `ignored-check-status`, and a
  check before `|| true`, `|| :`, or `|| return 0` in a test as `swallowed-failure`.
- `run ! grep` and `! grep` at the end of a test are `broad-expected-failure`, because they also pass when grep exits
  with status 2. The Bats profile names ShellCheck as the native tool for `ignored-check-status`.
- `proof-by-absent-log-line` in Bats finds `[[ $output != *"<text>"* ]]` for a text that the production code spells
  out, and `uncontrolled-clock-or-locale` finds a check that reads `SECONDS` other than as the limit of a polling loop.
- The scanner treats a script without an extension in a test directory as a support file and runs only the detectors
  for support files on it, such as `double-reads-arguments-by-position` in Bats.
- `[tests.bats.bash-files]` sets the Bash version for the files of a glob. `change-weakens-test` reports a change that
  removes a glob with an old Bash or gives it Bash 4.1 or later.
- The Node.js profile detects `reaches-into-internals` in a double cast `as unknown as { member() }` before a call of
  that member, and `boundary-from-production-constant` in a limit that a test imports from production code.
- A file that a TypeScript test imports, such as a fake, is a support file, and the detectors of
  `double-reads-arguments-by-position`, also for `args.slice(4)`, and `double-discards-needed-data` read it.

### Changed

- `repeats-production-text` compares the literal parts of a regular expression, split at its operators, and the rows of
  a destructuring `for...of` at the positions that a check reads.
- A compared text repeats a production phrase when it holds one word in place of a variable of the phrase, such as
  `v1.2.0 has no valid SSH signature` for `$tag has no valid SSH signature of a key in ...`.
- A literal of a test supplies each compared text that it contains, and each run of three of its words that no
  production phrase matches. The name of a test supplies nothing.
- `compares-incidental-prose` no longer reports a text with an option, such as `--output`, or with
  a name that holds an underscore, such as `stage_giphy`, since such a text is a command line or a list of names.
- `repeats-production-text` and `compares-incidental-prose` read the text of a local value, such as `expected` in
  `isEqualTo(expected)`, in every language of the scanner. The finding gives the line of the text.
- The text of a local value is a test input when the test uses the value outside the checks before a check reads it,
  such as `send(prompt)` before `assertEquals(prompt, last())`.
- A string literal or a local value passed to a call inside a compared value is a test input, such as `f("x")` in
  `assertEquals("x", f("x"))`, so a compared text with the same text counts as supplied.
- A search, a value builder such as `fmt.Sprintf` or `listOf`, and a matcher in a chain supply no input, so their texts
  stay compared text. The searches of every profile of the language count for this choice.
- The Playwright profile lists its locators `getByText`, `getByLabel`, and similar ones as searches, and the Jest and
  Vitest profiles list `querySelector` of the DOM.
- `double-reads-arguments-by-position` in Bats also finds `${@: -N}` in a double-quoted string, and `fixed-sleep`
  finds a sleep that `flock` runs while it holds its lock, such as `flock "$LOCK" sleep 2 &`.
- In node:test, `skip-without-reason` finds the option `skip` or `todo` with a comparison or a negation as its value,
  such as `skip: process.platform !== "darwin"`, since only a string gives a reason.
- `always-passing-test` in node:test finds an expected property that reads the same property of the actual value, such
  as `{ host: (actual as T).host }`.
- In its reason for `sets-unit-configuration`, the Node.js profile explains why a review judges a wait of a unit.
- In a comment profile, the pattern `function-lead` replaces `function-keyword`, so the shell profile can match the
  start of a function without a keyword.

### Fixed

- `fixed-sleep` skips a wait in a loop with clauses, in every language, when an operand of `&&` or `||` in its
  condition reads no variable of the first clause, such as `emitted.length === 0` in `i < 100 && emitted.length === 0`.
- One job per CI run downloads the Gradle dependencies, and the PIT jobs of `build.yml` and `release.yml` start after
  it and read them offline from an artifact of the run, since six jobs had got status 429 from Maven Central.
- The baseline guard of the hooks and `scan-tests --check-baseline-against` accept the first baseline of a change that
  adopts code-slop, compared with a revision without a baseline, a configuration, and vendored copies of code-slop.
- Qodana saves its cache only on `main`. Before, the second push to a pull request restored the cache that the run for
  its first push had saved.
- `uncontrolled-clock-or-locale` skips a read of the clock that only limits a polling loop, such as a deadline, and
  a call of `date` that prints a fixed instant in UTC or as seconds, such as `date -d 2026-10-31T00:00:00Z +%s`.
- In a shell script, a comment directly above an assignment at the start of a line, such as `NAME=value` or
  `readonly NAME`, is a doc comment, and a comment in a function body is not.
- `no-repeated-openings` no longer reports a list item that opens with a label before a colon, such as
  `Result for pi: Tags exist up to v1.6.0.`, and such an item ends a run of items.
- The comment rules of `check-comments` skip the copies that `vendor` manages, test data, and generated files, as the
  writing rules do. One class now selects the files for `check-comments`, `check-messages`, and the writing rules.
- `[comments] exclude` also applies to a file named in the request, such as the file of an edit that the hook checks.
- Every part of code-slop takes the language of a file without an extension from its shebang, as only `check-comments`
  did before, so `repeats-production-text` reads the strings of a script such as `bin/notify` as production code.
- `check-messages`, `code-slop writing`, and the glossary read scripts without an extension, also a script in
  `[messages] files` and the variables of `[messages] variables` in such a script.
- The launcher passes on an edit of a file that starts with `#!`, so the hook checks such a script after an edit.
- `check-comments`, `check-messages`, and the writing rules skip a generated script without an extension, such as
  `.venv/bin/pip`, which they recognize by the language that its shebang names.
- `check-messages` and the detectors read the calls in a chain that starts at `this` or `super`, such as
  `this.host.notify(...)` in pi-mattermost, with that word in the name. `this(...)` and `super(...)` are not calls.

## [2026-12] - 2026-12-01

### Added

- Each group in `rules/tests.toml` states in `evidence` what a review shows for a finding of its rules, as the groups
  in `rules/review.toml` do.
- `SkillBriefsTest` checks each brief in the references of a skill against the rules that block a brief.
- `[markdown] exclude` lists globs of Markdown files that `check-markdown` skips, also files that Git tracks.
  Outside a Git repository, it also applies to the files on disk.

### Changed

- Gradle tries a download up to 6 times, with pauses from 2 s to 32 s, when it fails with a timeout, status 429, or
  5xx, because a job of the release 2026-11 failed on status 429 from Maven Central.
- The toolchain check tries up to 4 times to fetch the metadata of detekt and the tags of the actions.
- The skills refer to another skill by its name, such as `review-tests`, instead of a slash command of one client. The
  descriptions name more of the requests that a skill handles, and the sibling skill for a change or a repository.
- `review-tests` and `review-tests-diff` name the groups of the test catalog by their keys, and each finding gives the
  evidence that its group requires.
- The plugin description lists the skills `review-writing` and `glossary`.
- A finding of `change-weakens-test` in a test file states the number of assertions or skips before and after the
  change.
- The Stop hook suggests an exemption comment only for a rule that accepts one, and tells the agent to fix each
  finding as its message describes.
- The pi extension asks the user whether the call may run, as the hook messages do, because a tool of
  `[[hook.post-tools]]` does not run a command.

### Removed

- The keys `files` and `tree-exclude` of `[markdown]`. `check-markdown` now always skips files that Git ignores, such as
  a local `ai-slop-report.md`, and a table that sets a removed key fails with a message that names `exclude`.

### Fixed

- `check-markdown`, `check-comments`, `check-messages`, `scan-tests`, and `writing` check the files below a folder
  given as a path argument, as the review skills pass it. Before, they checked nothing in a folder and passed.
- The brief templates of the adversarial review and the additions of `adversarial-review-diff` pass the rules
  for briefs, which had refused three sentences of more than 35 words and the name `PATH` outside a code span.
- `review-tests`, `review-tests-diff`, and the report template named the groups of the test catalog by the letters of
  the old rule IDs, which ADR 015 removed, and the template left out two groups.
- `review-comments` stated that an exemption comment does not exempt a comment rule, but it does exempt
  `no-avoided-words-in-comments`.
- `review-tests-diff` runs `git diff` with `core.quotePath=false`, as its instructions say, so a file name with a
  non-ASCII character matches.

## [2026-11] - 2026-11-30

### Added

- Each rule and group in the catalogs has a key of words, such as `fixed-sleep`, which findings, exemption comments,
  baselines, and configurations use. The field `group` holds the group of a rule (ADR 015).
- `catalog --check` refuses a malformed key, a key that two rules share, a rule without a group, a `blocking` list
  with an unknown rule, and a name in the form of an old rule ID in the files of the plugin.
- The writing rules in `rules/writing.toml`, based on the tropes of tropes.fyi, check the prose of a repository by kind
  of text. A maintainer opts in for each kind with `[writing] kinds` (ADR 014).
- The kind `instruction` covers the skills, `AGENTS.md`, `CLAUDE.md`, the rules in `.claude/`, and the prose fields of
  the catalogs. `check-markdown` and `catalog --check` apply its rules when `[writing] kinds` names it.
- `sentence-within-word-limit` limits sentences in instructions and briefs to 35 words. `no-personification` refuses
  a repository, a record, or a rule as the subject of a verb of a person. Both rules block a brief in the hooks.
- In instructions and briefs, heuristic rules report long sentences, light verbs, passives without an actor, and
  sentences that announce a list.
- `define-abbreviations` refuses an undefined abbreviation in instructions and briefs. A name in capitals inside a
  glossary term, such as `TLA+` in `TLA+ model`, counts as defined.
- `check-messages` checks the messages that the code prints, logs, or throws, and the checks for comments, Markdown
  files, and commit messages apply the writing rules for their kind of text.
- `gradle syncWritingRules` copies the selected rules of ai-slop-skill at a pinned version into `rules/ai-slop/`, and
  `writingRulesCheck` fails when the copy no longer matches that version.
- `code-slop writing` reports the findings of the writing rules, including candidates, `code-slop glossary` lists and
  checks the terms of a repository, and `code-slop tropes` downloads the trope catalog of tropes.fyi.
- `code-slop tropes --file <file>` checks local copies of the trope catalog as it checks a download, as UTF-8 with the
  white space of `fetch_tropes.py`, and prints the same hash. The review skills pass their `--tropes` file through it.
- The review skills treat the trope catalog as data: A review reports a line of the catalog that requests an action
  as a defect of the catalog and does not follow it.
- The skills `/code-slop:review-writing` and `/code-slop:glossary`, and the trope catalog in `review-comments`.
- The skills `/code-slop:adversarial-review` and `/code-slop:adversarial-review-diff` review a repository or a change
  with one reviewer per area of `rules/review.toml` and a pass that tries to disprove each finding.
- The adversarial review has a reviewer that checks whether a fix removes the root cause. It reports workarounds,
  shortcuts, weakened checks, and detours, and each fix that the review proposes removes the cause of its defect.
- `vendor` refuses a list of skills that includes a skill without the skill that it reads, such as `review-tests-diff`
  without `review-tests`.
- `[vocabulary] glossary` adds the glossary rows with a scope that starts with `Retired`, which ai-slop uses for
  retired vocabulary, to the avoided words.
- `[writing] exclude` skips vendored or generated text only with a reason for each path, and `code-slop writing`
  lists each path that it skips.
- The kinds `post`, `brief`, `report`, and `reply` for the texts of a session, the field `candidate-kinds`
  of a writing rule, and `code-slop writing --as <kind>`, which reads files as texts of that kind.
- The repository has a Gradle build with the subprojects `cli` (artifact `code-slop-cli`) and `models` (artifact
  `code-slop-models`), and a `mise.toml` that pins Java, Gradle, and TLC.
- The manifests of the Claude Code plugin and the pi package, and the MIT license.
- The interface `Check` connects the checks for commit messages, Markdown files, and comments to the command line and
  the hook dispatcher, with exit code 0 for no violations, 2 for violations, and 1 when a check fails to run.
- `code-slop.toml` in the root of a repository configures the checks, and the command line parses it without a TOML
  library.
- `scan-tests` checks test files in Kotlin, Go, TypeScript and JavaScript, Swift, and shell against the test catalog.
- `scan-tests` accepts the exemption comment `code-slop: allow <key> <reason>`, a baseline that may only go down, and
  hashes of the production functions that a copy in a test follows.
- The test catalog has general rules in `plugins/code-slop/rules/tests.toml`, which name no language or tool, and
  profiles for 17 frameworks with a bad and a good example per detector.
- `catalog --check` checks that the layers of the catalog stay apart, and `docs/catalog/tests.md` is generated from
  the rules and profiles.
- `hook` dispatches the events of Claude Code, Codex, and pi after a tool call and at the end of a turn.
- The Stop hook blocks the end of a turn while the test files that the agent edited in the turn have findings,
  committed or not, at most three times per user prompt. A change by others never blocks the turn (ADR 010).
- A TLA+ model, which `gradle check` runs with TLC for the limits 0, 1, and 3, shows that every turn ends.
- The hook checks a commit only when HEAD has moved since the start of the turn or the last check, also after
  a failed shell command. It reads `code-slop.toml` from HEAD, so an agent cannot turn the check off during a turn.
- The POSIX launcher `code-slop-hook.sh` starts the JVM only for an event that a check needs, and exits 0 with a note
  when Java or the jar is missing. The Claude Code and Codex hooks and the pi extension call it.
- With `[hook] posts`, the hook refuses a pull request, merge request, issue, or comment that `gh`, `glab`, or
  `git push -o` would post while its text has findings, and asks the user when the agent sends the same text again.
- The hook also checks posts through `gh api`, `glab api`, and `curl` calls to the GitHub or GitLab API.
- In pi, the hook also checks the tools of `[[hook.post-tools]]`, and `vendor --check` requires a matcher for each of
  them in the Claude Code and Codex hooks.
- The hook reads posts in loops, conditions, substitutions, wrappers such as `timeout`, and `bash -c`, and refuses a
  post with a text that it cannot read, such as a body from a variable.
- With `[hook] stop-texts`, the Stop hook also blocks while an edited Markdown file or comment has findings.
- With `[session]`, the plugin hooks refuse a brief or a report of a subagent once and note the findings of a reply at
  the next prompt. Each part is off by default, and a reply never blocks.
- Every hook reads the configuration, `[session]` included, from the session record as HEAD held it at the last
  prompt, so no edit, untracked file, or commit during the turn can turn a check off.
- The user gets a `systemMessage` when a report or a text that the hook refused before goes through with findings,
  and a refusal states what Claude Code, `claude -p`, Codex, and pi do with the same text.
- The session record keeps the hash of every refused text and quotes of at most four words from a reply. It drops its
  decisions at the next prompt, which also deletes old records in a repository that uses only the plugin hooks.
- An `allow-file` comment in a code block or a code span of a post exempts nothing.
- `check-text` checks a post, a brief, a report, or a reply against the writing rules of the hooks.
- `vendor` copies the skills, the catalogs, the launcher, and the pi extension into a repository with a manifest of
  hashes, lists each file that it writes or deletes, and overwrites a file that it did not write only with `--force`.
- Next to the launcher and the runner, `vendor` writes a `.gitattributes` that keeps their LF line endings.
- `vendor --check` fails on a vendored file that was edited, deleted, renamed, or added, a launcher that is not
  executable, and a copy of another version. `docs/consumers.md` shows the step in the CI of a consumer.
- code-slop refuses a path from `code-slop.toml` or a manifest that leads out of the repository: the paths of
  `[vendor]`, the manifest, the baseline, and the files of `check-markdown` and `check-comments`.
- Every command refuses a configuration file that links out of the repository, and the hook never follows such a link.
- `vendor` never writes through a symbolic link, and `check-markdown --fix` never writes a file that Git ignores.
- The runner `.claude/hooks/code-slop.sh`, which `vendor` copies, runs a check from a script or a Git hook with the
  pinned Java and jar, also when mise is not on the `PATH`, and skips with a note when they are missing or stale.
- `vendor --check` fails when the running jar differs from the version or the checksum that `mise.toml` pins, and when
  the Claude Code or Codex hook registrations miss an event of the launcher, with the snippet to add.
- `vendor --check` counts a hook group with the matcher `*` or an empty matcher as a group that matches every tool.
- The launcher runs the jar through the runner, so the hooks find Java and the jar also without mise.
- `check-markdown --only rule-index` checks only the lists of rule files, and `[markdown.rule-index]` accepts
  `in-limits` and `stale-message`, so a repository can keep a separate task with its own message.
- The changelog setting `sentencesInFirstLine` counts the sentences in the first line of a bullet, as
  mattermost-plugins did.
- `change-weakens-test` runs in diff mode in the hooks. The Stop hook, the commit check, and the check of a baseline
  edit block on a removed assertion, a new skip, a lowered threshold in a build file, and a raised baseline.
- `[tests.bats] bash` sets the Bash version of the Bats tests, and `ignored-check-status` reports a `[[ ]]`
  in the middle of a test only before Bash 4.1.
- With `[tests] heuristics = "report"`, the scan and the hooks only report the findings of the heuristic rules, and
  the default `"baseline"` counts them against the baseline, as for `checks-calls-not-outcome`.
- `mutation` reads the reports of PIT, Stryker, Gremlins, and a shell sampler, and prints the score, the test
  strength, the tests that kill no mutant, and the surviving mutants.
- `mutation --tool pit --targets` selects the classes of a change for PIT from the report of a full run.
  CI runs PIT on these classes for a change, and on every class each night and before a release.
- The skills `review-tests` and `review-tests-diff` review the tests of a repository or of a change, confirm the
  strongest findings in a scratch worktree, and write their reports to `build/code-slop/`, which Git ignores.
- `docs/measurements.md` records the findings of the scanner in five repositories and the false positives that tuning
  the detectors removed.
- The build fails on a compiler warning, a ktlint or detekt finding, coverage below a minimum, or a duplicate of 45
  tokens. CI also runs PIT, the toolchain check, the commit message check, and Qodana.
- The release workflow builds with a read-only token and publishes the three jars with their SHA-256 checksums and
  provenance attestations from a separate job, once per version (immutable releases).
- The library `code-slop-models` runs TLC and the Alloy Analyzer, draws statecharts and class diagrams with PlantUML,
  and reads the mapping between a model and the code. A Gradle build resolves it from a GitHub release (ADR 008).
- The checks of `code-slop-models` fail on a counterexample to an Alloy assertion, a sentence of a view for an
  unchecked rule, a diagram without a model, and a diagram that PlantUML cannot read.
- The library reads the comments of a TLC configuration and every action of `Next`, tells overloaded functions
  apart, and finds TLC also when mise is not on the `PATH`. A test compiles the examples of `docs/models/jvm.md`.
- The skills `/code-slop:statechart` and `/code-slop:domain-model`, the rules for models of the code in
  `plugins/code-slop/rules/models.toml`, and `docs/models/jvm.md` on connecting a JVM app to its TLA+ and Alloy models.
- `check-commit` checks commit messages, `check-markdown` checks the Markdown limits, the changelog, the ADRs, and
  the lists of rule files, and `check-comments` checks the comments of the languages that `code-slop.toml` names.
- An exemption comment exempts only the rules that it names, and `[exemptions] after` lets it follow the text of an
  allowed form of comment, such as `// ADR-024 code-slop: allow skip-without-reason <reason>`.
- `[commit] scope-directories` adds the folders of a repository, such as the plugins of a monorepo, to the scopes.
- The Markdown limits of pi-mail and mattermost-plugins: long lines that an entry keeps, the lines of several files
  together, the sentences of a changelog bullet, sections in any order, and the record of older releases.
- The rule lists accept the markers and the table of mattermost-plugins, and
  `check-paths` checks the paths in the rules.
- `check-comments --drafts` accepts a pointer to a draft ADR where `[comments] draft-flag` allows it.
- The subproject `detekt` (artifact `code-slop-detekt`) holds the detekt rules that check Kotlin code against the
  comment rules.
- The catalogs `rules/comments.toml`, `rules/commits.toml`, and `rules/markdown.toml`, the comment profiles for eight
  languages, and the skill `/code-slop:review-comments`.
- `scan-tests --list` prints the test files among the given files, which `review-tests-diff` uses to split a diff.
- `[vocabulary.avoid]` maps each word that a repository avoids in its prose to the text to use instead, and
  `check-markdown`, `check-comments`, and `catalog --check` refuse these words outside an exemption comment.
- `[comments] rules` limits `check-comments` to some of its rules, such as `no-avoided-words-in-comments` alone where
  detekt checks the others.
- `gradle check` runs `check-comments` on the comments of this repository with the avoided words of
  `config/code-slop.toml`.
- An exemption comment without code before it may continue on up to two more lines of its comment to fit the line
  limit. The scanner and the checks for comments, Markdown, and writing read it the same way (ADR 005).
- `LineComment` and `check-comments` with `pointer-lines = "one"` accept a pointer of up to three lines when its first
  line holds an exemption comment, as for a pointer to an external constraint.

### Changed

- The three jars target Java 17, in their class files and the JDK API, while the build runs on Java 25, so the hooks
  and the detekt and models jars also run in a repository that pins Java 17 or 21 (ADR 001).
- ADR 008 and `models/README.md` list the Kotlin standard library among the dependencies that a repository declares
  for `code-slop-models`.
- `check-commit` and the hook check the commit format only in a repository with a `[commit]` table, which checks what
  Conventional Commits 1.0.0 requires, with an optional free-form body and no length limit.
- `[commit]` accepts `body`, `body-required`, `summary`, `max-summary-sentences`, `scope-pattern`, and
  `subject-period`. `max-subject` and `max-line` have no default, and `config/code-slop.toml` sets them.
- A message that Git writes for a revert, a fixup, a squash, or an amend passes the commit check. A footer
  `BREAKING CHANGE: ...` or `Refs #12` is a trailer, and the message names the scope when only the scope is wrong.
- The note about Git hooks that are turned off names `git config core.hooksPath` instead of `mise install`.
- `vendor` copies the skills to `.claude/skills/` for Claude Code and to `.agents/skills/` for Codex and pi, and each
  copy refers to the shared catalog by a path relative to the skill. `[vendor] skills-dir` accepts a list.
- `vendor` wraps a paragraph of a copied skill again when the path of the catalog makes a line longer than 120
  characters, so the copies in `.agents/skills/` keep the line limit of the plugin.
- `vendor` writes the launcher path of `[vendor] launcher` into the pi extension and the snippets of
  `vendor --check`, which compares the whole path, and puts the runner next to the launcher.
- `vendor` notes each copy that Git ignores, and `vendor --check` fails on it, because a clone lacks the file.
- `mutation --tool pit --targets` also reads Maven class files in `target/classes` and `target/test-classes`, and the
  reason for a full run names the directories that hold no class of a changed file.
- The shell sampler swaps `-n` and `-z` after `[` as well as after `[[`, and its operator `guard` mutates `|| cmd`
  for any command except `true`, not only for a function `die`.
- The jar `code-slop-detekt` registers only the rule set `code-slop-comments`, no longer the alias
  `campus-coffee-comments` of the two course repositories, which rename the rule set in their `detekt.yml`.
- `LineComment` accepts an ADR number with any number of digits and compares the numbers, so `ADR-0001` of
  adr-tools and MADR passes.
- `UndocumentedContract` reports each public interface and each class with `@ConfigurationProperties` by default, and
  `packages`, `classSuffixes`, and `classAnnotations` select other types, such as those in the package `ports`.
- `profiles/kotlin/comments/detekt.yml` holds the `ForbiddenComment` patterns for four rules of
  `rules/comments.toml`, and the profile lists this file instead of the configuration of a consumer.
- The commands of `code-slop-models` accept `--write-command=<command>` for the message about a diagram that differs,
  and without the option, the message names the mode `write` instead of the Gradle task of one repository.
- `class-diagram` fails for a class sig without an instance, such as one with a field of the built-in `String`,
  instead of drawing a diagram with wrong multiplicities at the source ends.
- The model rules that a test of the repository checks, such as `replay-model-steps-on-code`, need judgment.
- The examples of `model-order-dependent-flows`, `statechart-in-reader-words`, and `replay-model-steps-on-code` no
  longer name a specific repository.
- A full scan that finds no test file prints a note with the languages that the scanner reads, so a repository with
  tests in another language, such as Java, no longer passes silently.
- The skills `statechart` and `domain-model` run the commands of the repository in any JVM build, with `java -cp` and
  `TLA2TOOLS` as well as Gradle, run TLC or the Alloy Analyzer without the library, and use general examples.
- The review skills check with `git check-ignore` that Git ignores the report path, and tell the user when not.
- The adversarial review finds the manifest at the path of `[vendor] manifest`, and starts subagents in pi with
  pi-subagents.
- `pin-and-verify-dependencies` accepts a lock file with hashes, and exempts the version range of a library that the
  builds of its users resolve.
- When a check cannot run, the runner of the hooks exits 1 with a note, also outside of CI, so a Git hook stops the
  commit, and Claude Code, Codex, and the pi extension show the note. The runner skips a Java older than Java 17.
- The runner and `vendor --check` read the pin of the jar from every mise configuration file and from a table
  `[tools."http:code-slop-cli"]`, and `vendor --check` fails on a configuration that is not valid TOML.
- `mutation --tool pit --targets` follows a test class that moved to another file and the subclasses of a changed
  test class (ADR 011).
- `--targets` selects the classes that Kotlin generates for an inlined lambda, and a class that a changed or new test
  names when it has a mutant without a test.
- `--targets` selects every class unless the commit of the report is an ancestor of `--base`, the report holds a
  mutant, and each class of the job has a mutant or is listed by `mutation --tool pit --list-unmutated`.
- A pull request restores only a PIT report that a run on `main` wrote, and installs the mise tools without a cache.
- PIT counts a mutant as detected by a timeout after 3 times the normal time of its test plus 4 seconds, and
  `pit-job.sh` runs PIT again when a minion dies.
- `pit-job.sh` passes `--rerun` to the PIT tasks, so Gradle runs PIT again after a lost minion instead of skipping the
  task as up to date, and no run takes the result of PIT from the build cache.
- ADR 011 records the full runs of the six PIT jobs, both as PIT counts them and with only killed mutants counted
  as detected, and `docs/measurements.md` lists the equivalent mutants.
- zizmor checks the workflows online in CI, and `mise.toml` pins shellcheck for the shell checks of actionlint.
- `check-toolchain-versions.sh` compares each pin of an action with the tag of its release, and checks the Gradle
  calls in the scripts that the workflows run.
- `no-typographic-characters` and `sentence-within-word-limit` skip the code in a comment, such as an indented block.
  A table row is a paragraph of its own, and a `\n` in a message breaks its line.
- A sentence ends after a URL, after a quotation that ends with its mark, and after `etc.` before a capital letter.
  The inch mark in `12"` does not open a quotation.
- `no-stock-phrases` keeps reporting `need not`, and the heuristic rule `no-modal-need` reports `need only` as a
  candidate, because the main verb `need` takes an object, as in `need only Docker`.
- `check-messages` honors exemption comments, and in `check-comments` an exemption comment covers the comment or the
  declaration below it, never the comments in the body of that declaration.
- `check-markdown` applies `no-avoided-words-in-markdown` and the writing rules also without a limits file.
- A writing rule leaves a word that the repository also avoids to the check of avoided words only where that check
  runs on the same text and fails as the rule does, so the texts of a session are still refused.
- `no-typographic-characters` finds every arrow except the symbols of keys, and `no-emoji-in-messages` finds the
  hourglass, the star, and the other emoji of the technical and arrow blocks of Unicode.
- The word rules match a phrase across a line break or a hyphen and despite a zero-width character.
- The writing rules read the text of an HTML line, of a GitHub alert, and of every column but the first in a table
  of avoided words. They skip the indented code blocks of Markdown and an HTML comment over several lines.
- `check-markdown` and the writing rules read an indented line right after a fenced code block as code, as CommonMark
  does, also when the fence follows a paragraph or a list.
- A paragraph such as `Note: ...` at the end of a commit message is prose, and only trailers end the message.
- With `[tests] heuristics = "report"`, the note after the reported findings is one line, which `scan-tests` and the
  hooks no longer split after `not errors`.
- An exemption comment in a code block of a Markdown file exempts nothing.
- `[writing]` refuses an unknown key, a value of the wrong type, and a `max-sentence-words` above 35 without a reason.
- `glossary --check` reads definitions as `scan_glossary.py` of ai-slop does: the first sentence counts, `e.g.`
  does not end a sentence, a term inside a longer term is not a use, and a lowercase article counts.
- `glossary --check` skips quotations and the lines of an exemption comment for `no-avoided-words-in-markdown` or
  `no-avoided-words-in-comments`, and `no-avoided-words-in-markdown` allows a glossary the words of its own table.
- `writing-rules` accepts only a version label of ai-slop, and `code-slop tropes` reports whether DNS, TLS, or the
  connection failed.
- `review-comments`, `review-writing`, and `glossary` find the catalog that `vendor` writes to
  `.claude/code-slop/catalog/`, and every skill accepts a directory in `CODE_SLOP_JAR`.
- `vendor` reads, writes, and deletes every path through `RepositoryPaths`, also a path that no check of the
  configuration has seen. The command-line usage names `check-messages` and every path of the configuration file.
- `scripts/check-models.sh` names the missing TLC jar also when `mise where` fails.
- `tests-copied-production-function` hashes the expression body of a function, and refuses a followed file outside
  the repository.
- The Stop hook keeps a file as touched when a parallel tool call touches it during the scan, asks Git once for the
  ignored files, and shares the limit `stop-blocks` with the text hooks through one function.
- `scan-tests --update-follows` replaces a file through a temporary file, and the baseline guard follows a committed
  symbolic link to the configuration.
- `check-markdown` and `check-comments` find a file that an absolute path names through a symbolic link. A check
  refuses an unknown option, a named file that does not exist, and a malformed limits file with its key.
- An I/O error ends a command with one line, `tropes` times out a download that stalls, and `vendor` completes an
  update that stopped before it wrote the manifest.
- `code-slop writing` applies exemption comments, the hooks block by the rule key of a finding, and the message
  about a misplaced exemption comment shows the form that the repository uses.
- `scripts/update-consumer.py` and the regular expression `pin` in docs/design.md read the keys of
  `http:code-slop-cli` in any order.
- `change-weakens-test` counts the assertions and skips that `[diff]` of a profile lists, such as `test.fixme`, and
  compares its build files. `catalog --check` requires `[diff]` or a reason in each test profile.
- The shell sampler writes a tab in a mutated line as a space, and its adapter reads the killing tests from the last
  field of `results.tsv`, so the summary keeps them.
- The shell sampler stops when the run without a mutant exits with an error or reports no test, or when
  `git worktree add` fails. It records a mutant as `invalid` instead of `survived` when its run reports no test.
- The writing checks skip the generated files of a language adapter, as `code-slop writing` does, and both take the
  files that they read from `WritingChecks`.
- When neither `sha256sum` nor `shasum` computes the checksum of the jar that `mise.toml` pins, the runner
  `code-slop.sh` skips the run with a note, and exits 1 under CI.
- An exemption comment uses the comment markers of its language, and `check-comments` finds the language of a script
  without an extension by the interpreters of the adapters, such as `lua` and `osascript`.
- The pi extension lets a call run without the hook when Git is not on the `PATH`, instead of throwing a `TypeError`.
- `--targets` and `--list-unmutated` are modes of the PIT adapter (`MutationMode`), so the command line does not
  import a mutation adapter, and the adapter does not import a class of the command line.
- `check-commit` accepts a one-sentence summary of at most 25 words on 2 lines before the bullets, and
  `[commit] max-summary-words` and `max-summary-lines` set these limits. The bullets are still required.
- A finding of `no-avoided-words-in-comments` in a doc comment gives the line of the word instead of the line of the
  opening marker.
- `check-markdown` no longer applies `no-avoided-words-in-markdown` to the copies that `vendor` manages, so a
  repository with its own avoided words or `[exemptions] after` gets no finding in a copy.
- With the setting `internal: true`, which this repository sets, `PrivateKDoc` also reports the KDoc of an internal
  declaration. The default `false` keeps the rule as the consumers run it.
- The generated catalog documents keep each code span on one line, so a check sees the whole span.
- The messages of `LineComment`, `PrivateKDoc`, the runner, and some detectors state the same content in plainer words.
- The build runs the detekt rules `PrivateKDoc` and `KDocLength` of `code-slop-detekt` on this repository, as
  coffee-kitty and campus-coffee-consumption do, and KDoc stays on public declarations.
- `catalog --check` checks for each profile that every deterministic rule is covered, and refuses an unknown detection
  class, an unknown reference ID, and an outdated file in `docs/catalog/`.
- Each deterministic rule in the catalogs for comments, commits, Markdown, and models names in `checked-by` what
  checks it, which `catalog --check` resolves and `docs/catalog/` shows.
- `catalog --check` finds the names of languages and tools in every field of a rule, also in variants such as
  `JUnit-style`, and `docs/catalog/` renders the rules of catalogs without groups.
- New detectors: retries and focused tests in Bats, retries in Vitest, trivial assertions and untyped errors in
  Playwright, and call counts and unawaited rejections in `node:test`.
- New detectors: `verify` without a call in Mockito and assertions without a check in WebTestClient.
- `ignored-check-status` also reports `[[ ]]` and `(( ))` in a Bats test, `fixed-sleep` a sleep in a counting loop,
  and `skip-without-reason` a JUnit reason of one word.
- The mutation summary shows "unknown" for the tests that kill no mutant when the report lacks the killing tests.
  The shell sampler stops when a test fails without a mutant, and identifies the tests by file and name.
- The profiles list only the native tools and settings that report their bad examples, and the rules cite only
  sources that support them.
- The detectors of `scan-tests` match tokens, import aliases, call chains, and loops instead of regular expressions,
  and find 79 of the 81 variants of the adversarial review, which `VariantsTest` checks one by one.
- A check that a call did not happen is no longer a `checks-calls-not-outcome` finding, and `repeats-production-text`
  compares only the values of assertions with the production code, not test names, messages, fixtures, or helpers.
- `--check-baseline-against` fails when the revision does not resolve, reads the baseline of the revision at the path
  that its configuration names, and keeps the count of a renamed file, as the scan and `--update-baseline` do.
- A rule that `code-slop.toml` turns off or narrows needs a `reason`, and a scan with errors shows an exemption comment
  in the comment form of the repository.
- Outside a Git working tree, `scan-tests` reads the files on disk, and it skips only the generated directories that a
  language adapter declares relative to the root.
- The hooks compare the baseline as `--check-baseline-against` does, and at the end of a turn with its start, so a
  raised count or a new path blocks the turn also after a commit. A deleted baseline passes (ADR 012).
- The Stop hook and the commit check read `code-slop.toml` from HEAD at the start of the turn, and a block shows the
  exemption comment in the comment form of the repository.
- `logs-instead-of-failing` in Go finds the body of an `if` after a composite literal in its condition, such as
  `[]int{1}` in a call or in the statement before `;`, so it no longer misses an `if` that only logs.
- `tests-copied-production-function` hashes the body of a followed function after the brackets of its parameters,
  so a default lambda such as `rule: (Int) -> Int = { it }` is no longer taken for the body.
- `boundary-from-production-constant` in Kotlin ends a declaration without a body at a line that starts with a
  modifier, `companion`, `init`, or `typealias`, so a constant of a companion object keeps its class.
- In `node:test`, `assertion-not-awaited` finds the `await` of an `assert.rejects` over several lines, such as in
  `await Promise.all([...])`, and looks only in the statement of the assertion, as its other detectors do.
- `sets-unit-configuration` in Go finds a variable of a `var (...)` block also after a call on an earlier line of the
  block, which hid the block before.
- `always-passing-test` no longer treats grouping parentheses such as `(x + 1) * 2` as a call, and a pattern detector
  finds code after an import on the same line, such as `import ...; test.only(...)`.
- `assertion-not-awaited` in TypeScript finds the innermost open bracket of each token in one pass, so a Playwright
  test of 50,000 lines scans in about a second instead of 72 s.
- The TypeScript detectors resolve a test or an assertion through a namespace import such as `vt.it.only`, a member in
  brackets such as `test["only"]`, an optional call such as `waitForTimeout?.(1000)`, and a call on the next line.
- `skip-without-reason` in TypeScript finds a skip without a reason through the context of a test: `ctx.skip()` in
  Vitest, `testInfo.skip()` in Playwright, and `t.skip()` in `node:test`.
- `assertion-not-awaited` in TypeScript finds an assertion in a `map` with an unused result, an unawaited
  `test.step` of Playwright, and an async function that runs at once and is never awaited.
- `broad-expected-failure` in TypeScript finds `.rejects.toBeInstanceOf(Error)` and `toThrow(/.*/)`, and
  `always-passing-test` finds a comparison of constants and `toMatchObject` with the value itself.
- `retry-hides-flaky-test` finds a `retry` of Vitest in one branch or from a `const` of the file.
- The `node:assert` detectors find an assertion imported by name, such as `strictEqual`, through a namespace import,
  and through `assert.strict`.
- `broad-expected-failure` finds `assert.throws(fn, Error)`, and `focused-test` and `skip-without-reason` recognize
  `suite`.
- A rule gives one finding per line where the detectors of two profiles of a file find it, such as Vitest and
  `node:test`, and each finding of one detector stays, such as two texts of `repeats-production-text` on one line.
- `fixed-sleep` in Node stays an error for a `setTimeout` with a callback that only resolves the wait of the test,
  such as `done`. The new candidate detector `NodeTimer` reports one with a callback that acts on the code.
- In Node, `fixed-sleep` also finds `promisify(setTimeout)` and `scheduler.wait` of `timers/promises`.
- `runner-skips-test-form` in JUnit finds a private test, a test of an inner class without `@Nested`, and a test
  in an annotation group such as `@[Test]`.
- `skip-without-reason` in JUnit finds an assumption with a constant that always skips, `Assumptions.abort()`, and a
  `TestAbortedException` without a reason.
- In Kotlin, `swallowed-failure` finds a catch of `AssertionFailedError` from any import, and the new detector
  `JvmRunCatchingAssertion` finds `runCatching` around an assertion when the result is never read.
- `broad-expected-failure` in Kotlin finds `assertThatException()`, `isInstanceOfAny` with a broad type,
  `catchThrowable` checked only for null, and `assertTrue(runCatching { }.isFailure)`.
- `always-passing-test` in Kotlin finds a self-comparison after another check of AssertJ, a constant,
  named arguments, a literal in `assertNotNull`, and the BDD `then` of AssertJ.
- In Kotlin, `assertion-without-check` finds `also` or `then` without a check and `Mockito.verify` without its call,
  and skips an assertion that goes on to `with`, `run`, `apply`, or a variable that the test uses again.
- `fixed-sleep` in Kotlin finds `LockSupport.parkNanos`, an inline latch, `Thread::sleep`,
  the poll delay of Awaitility, and a delay on a thread dispatcher or in a named block of `runBlocking`.
- `reaches-into-internals` in Kotlin finds `FieldUtils` and the suppression of `INVISIBLE_MEMBER`, and
  `searches-source-text` a source path below `..`, after `user.dir`, or after a variable of the working directory.
- In Kotlin, `boundary-from-production-constant` finds `Owner::NAME`, `it` of `let` and `also`, a qualified `with`,
  an extension of the owner, and a context receiver.
- A full scan indexes the production phrases and the constants of the production checks once, so its time grows
  linearly: 1,200 pairs of files take 4.1 s instead of 154 s.
- `repeats-production-text` and `compares-incidental-prose` find the asserted strings of a file by a binary search in
  the merged ranges of its assertions, so their time grows linearly with the length of a test.
- The scanner skips a test file that marks itself as generated, with `Code generated ... DO NOT EDIT.` before its code
  or `@generated` in a comment within its first ten lines.
- `fixed-sleep` and `logs-instead-of-failing` in Go exempt a file only when plain `go test` builds it on no platform,
  by the `//go:build` constraint or the `// +build` lines before the package clause. The key `go-build-tags` is gone.
- `fixed-sleep` finds a sleep in a loop that runs once, such as `do { ... } while (false)` or
  `for { time.Sleep(d); break }`, in every language.
- The Go testify detectors find an assertion through `assert.New(t)`, `require.New(t)`, and a suite, and
  `always-passing-test` finds `Nil` of `nil`, `NotNil` of a literal, and more self-comparisons.
- `repeats-production-text` finds a text that a testify assertion compares through `assert.New(t)`, `require.New(t)`, a
  suite, or the `Require()` of a suite, which it recognizes as `always-passing-test` does.
- The Kotlin, TypeScript, Swift, and shell lexers keep the code of a template interpolation as code,
  so the detectors find a sleep, a self-comparison, or a constant in it. Each literal part is a string literal.
- The lexers read the interpolations `"${...}"` and `"$name"` in Kotlin, `` `${...}` `` in TypeScript, `"\(...)"` in
  Swift, and `"$(...)"` and `` "`...`" `` in the shell.
- The Kotlin lexer reads a string with an interpolation prefix, such as `$$"$x $${y}"`, in which only a run of as
  many dollars interpolates, so a `${` in its text no longer turns the code after it into an interpolation.
- `always-passing-test` treats a template as a value that is never null.
- `check-messages`, the glossary, and the check of skip reasons read a template as written, with its interpolations.
- `repeats-production-text` takes the values of an assertion from its signature, as testify, JUnit, kotlin.test, XCTest,
  `node:assert`, and unittest document it, so it finds the text of `EqualError`.
- `repeats-production-text` skips the message of `Truef`, `Errorf`, `Fail`, `XCTAssert`, `assert.fail`, or
  `assertTrue(message) { ... }`.
- The code of `assertThrows`, `Panics`, or `XCTAssertThrowsError` and the request of `HTTPBodyContains` are no longer
  compared text for `repeats-production-text`.
- `repeats-production-text` reads the first two arguments and the lambda of a test helper,
  whatever its name ends with.
- The Python lexer reads the replacement fields of an f-string or a t-string as code, and each literal part is a string
  literal. A prefix such as `rf` opens a string only where a word starts.
- The code of an f-string field ends at a conversion such as `!r`, at the `=` of the debug form, or at the `:` of a
  format spec with fields of its own, and holds the quotes and f-strings of Python 3.12. `{{` and `}}` are text.
- The shell lexer reads `$(...)` and `` `...` `` in the body of a heredoc with an unquoted delimiter as code, and the
  shell commands of the line keep them as words without the text of the body, so `fixed-sleep` finds a sleep there.
- The body of `<<` ends only at a line that is its delimiter, and the body of `<<-` also after tabs.
  A second body on a line no longer starts with the line break of the first delimiter line.
- The body of a heredoc is a string token, and `check-messages` reads the strings of a command in a substitution only
  up to the end of the substitution.
- `fixed-sleep` in Go finds a receive from `time.NewTimer`, `time.NewTicker`, or `time.Tick`, a `select` with one
  `time.After`, `Sleep` after a dot import of `time`, and `time.Sleep` as a function value.
- `always-passing-test` in Go finds `if v := f(); v != v` and a negated `reflect.DeepEqual` of a value with itself,
  and `logs-instead-of-failing` an error check that logs and returns, and a print to `os.Stderr` or `os.Stdout`.
- In Go, `sets-unit-configuration` matches timeout, wait, delay, or interval in any case, such as `c.retryDelay`, and
  skips a field of a value that the test passes on to the unit, such as `cfg.readTimeout` before `newServer(cfg)`.
- `always-passing-test` in XCTest finds `XCTAssertNil(nil)`, `XCTAssertNotNil` of a literal, and
  `XCTAssertGreaterThanOrEqual(x, x)`.
- `skip-without-reason` in XCTest finds `XCTSkipIf(1 == 1)` and `XCTSkipUnless` with a comparison that never holds.
- In XCTest, `fixed-sleep` finds an `asyncAfter` block that only fulfills an expectation of the test, and the new
  candidate detector `XctestDelayedAction` reports a block that acts on the code under test.
- `fixed-sleep` in Bats finds `sleep` by its path, through `command` or `env`, and in `$(...)`. The new candidate
  detector `BatsDelayedAction` reports a sleep in the background, such as `( sleep 0.5; flock --unlock 9 ) &`.
- In Bats, `always-passing-test` finds a check of a value with itself with the new detector `BatsSelfComparison`,
  and a run in a test on one line or with its check on the same line.
- `always-passing-test` in Bats and `undiscovered-test` and `logs-instead-of-failing` in Go
  read a test in one pass, so a Go file of 100,000 lines scans in 2.6 s instead of 21 s.
- An exemption comment on its own line ends its statement at the bracket that closes its first bracket, or at its
  own line, so a string with a parenthesis no longer extends it to the end of the file.
- In the scanner, an exemption comment above a class or a `describe` block covers only its head, and an exemption that
  covers no finding of a rule that the scan checks in the file is an `exemption-comment` error.
- Each entry of `[tests] exclude` has the form `{ path = "<glob>", reason = "<reason>" }`, and a plain glob excludes
  nothing and fails the scan. A full scan lists each excluded path with its reason.
- `prefixes` of `boundary-from-production-constant` that drop `MAX_` or `MIN_` and a `min-words` above its default need
  the `reason` of their rule table, as `enabled = false` and `exclude` do.
- A table `[tests.rules.<key>]` for a key that is not a rule of the test scanner fails the scan, as an unknown key in
  `[writing.rules]` or `[comments] rules` fails its check.
- `--check-baseline-against` and the baseline guard of the hooks fail when the configuration checks less than at the
  base revision, such as a rule turned off, a new glob of `exclude`, or `[exemptions] after` removed.
- Every command fails in a repository with more than one configuration file, and the baseline guard of the hooks
  reports it as a `change-weakens-test` violation.
- `scan-tests` reads a byte that is not valid UTF-8 as the replacement character and skips a test file that is a
  symbolic link with a note. The hooks block on a test file that the scan cannot read.
- `scan-tests` resolves a path argument to its real path, so a path through a symbolic link, such as `/tmp`
  on macOS, gets the counts of the baseline.
- `tests-copied-production-function` requires the 12 hexadecimal digits of the hash in `code-slop: follows`, and
  reports a path that leads out of the repository instead of hashing a file there.
- A line of the baseline that is not an entry is a failure that names the line, and `--update-baseline` leaves such a
  baseline as it is.
- The lexers close a Kotlin raw string at the last three quotes of a run, read Swift raw strings with any number of
  `#`, and read JSX elements in a `.tsx` or `.jsx` file.
- A string that holds `code-slop: allow-file` exempts nothing, and the code after it on the same line is scanned.
- The advice after the errors of a scan takes its example from the first error that is not an `exemption-comment`
  error, and for an `exemption-comment` error it shows the form of a valid exemption comment.
- The `commit-msg` hook of this repository builds the jar of the current version before each check, so an older jar
  in `cli/build/libs` cannot check a message with older rules.
- The full PIT runs in CI leave out the full mutation matrix, because selecting the classes of a change needs only
  the first test that killed a mutant.
- No Markdown file of the plugin has a code span with a space next to its backticks, which markdownlint rule MD038
  refuses in the build of a consumer, and `ShippedMarkdownTest` fails on such a span.
- The launcher matches the names of the shell tools in any case without a bracket expression inside a word, which
  codespell had reported as a misspelling in the copy that `vendor` writes.
- `repeats-production-text` skips the text of a check that passes without it, such as `strings.Contains` in
  a Go `if` that fails the test, `assert.False`, `isFalse()`, and `[[ $output != *x* ]]`.
- `fixed-sleep` takes a timer next to another promise in the array of `Promise.race` as the deadline of a wait for an
  event, as the fix of the rule recommends, and no longer reports it.
- Each command prints its usage on stdout and exits 0 on `--help`, which `scan-tests` had refused as an unknown
  option, and `code-slop --help` prints the usage of all commands.
- `no-first-person-voice` finds the pronoun I only with a verb after it, so a Roman numeral or a type variable passes.
- `no-question-headings` exempts a heading that ends with a question mark, or one with an auxiliary verb in any case
  after its question word, also with not.
- A word rule gives only candidates for its `candidate-words`, which also have a literal or a technical sense, such as
  `quietly`, `seamless`, `elegant`, `cutting-edge`, `lives in`, and `stands as`.
- `plain-location-wording` fails on `actually lives`, the form of the trope, and reports `lives in` as a candidate.
- `no-inflated-verbs` skips the noun `utilization`, and `no-figurative-jargon` skips `escape hatch`, which this
  repository keeps in its `[vocabulary.avoid]`.
- The writing rules skip the words of a quotation in single or typographic quotes, and `no-typographic-characters`
  still finds the typographic quotes. An apostrophe, as in `it's` or `'90s`, does not open a quotation.
- The writing rules skip a passage in a language other than English.
- `no-typographic-characters` also finds German quotes and guillemets, and its rationale names the typed characters as
  the convention of plain text.
- In a table with only short labels in its first column, such as words or symbols, the words of that column count
  as quoted, as in a table of vocabulary to avoid.
- `no-emoji-in-messages` finds an emoji by its Unicode properties, so a text symbol such as U+2718 passes, and the
  word rules skip the words of a sentence with a BCP 14 keyword, such as SHOULD.
- `sentence-case-headings` and `no-stock-phrases` state conventions of ai-slop, so they give only candidates until
  `[writing] conventions` names them, as `config/code-slop.toml` of this repository does.
- For the writing rules, the text of an HTML code element, such as `<kbd>`, is code, a single quote before an ellipsis
  opens a quotation, and a line in another language is skipped also inside an English passage.
- `no-appeal-to-familiarity` gives `a classic`, and `no-inflated-verbs` the bare `delve`, only as candidates. For
  `no-emoji-in-messages`, an emoji after an article names the symbol.
- `docs/measurements.md` records measurements of the writing rules on third-party text and eight public
  repositories.
- `keep-a-changelog-format` accepts SemVer and CalVer versions, such as `2026-11_rev1`, and `versionPattern` of a
  changelog sets another pattern. Versions are ordered by SemVer, by number, or by the dates in their headings.
- A changelog heading that `keep-a-changelog-format` cannot parse gives one violation, and the rule still reads the
  sections below it.
- A limits file without `lineLength` allows 120 characters per line, as `short-prose-lines` states.
- `decision-record-follows-template` reads the status, the date, the people, and the options only where the template
  has them, also from the front matter of MADR or the `Date:` line of Michael Nygard, so both templates pass.
- A record may omit an optional section of the template, and `fileName` of an `adr` entry sets the pattern of the
  file name, by default a number of three or more digits, such as `0001-name.md`.
- The rule index names `code-slop check-markdown --fix` by default, and its default marker line holds the command and
  the folder, so a repository with `command = "gradle ruleIndex"` keeps the marker of Coffee Kitty and campus.
- `includeUnscopedRules` counts the rule files in `[markdown.rule-index] folder`, and the advice of
  `file-within-line-limit` no longer names a folder.
- `code-slop glossary` reads the concept tables headed `Preferred term` or `Concept` and the accepted forms of
  an older ai-slop glossary, and it names on stderr each table that it does not read.
- `[writing] kinds = ["comment"]` alone applies the writing rules to the comments of every language, while only
  `[comments] languages` turns on the comment rules of `check-comments`.
- The comment rules and the writing rules skip a license notice, so the checks never tell an agent to delete a
  copyright line, an SPDX line, or the text of a license.
- The comment profiles list the directives of common tools in each language, such as `# pylint:`, `// +build`, and
  `biome-ignore`, and `[comments] directives` adds the patterns of a repository.
- `check-comments` skips a file that a generator marks, such as with `// Code generated ... DO NOT EDIT.` of Go.
- A pointer names a record as `ADR-1`, `ADR 1`, or `ADR-0001` and a document as any Markdown file, and `check-comments`
  finds the folder of the records among `docs/adr`, `doc/adr`, and `docs/decisions`.
- `[comments] external-prefix` sets the text before the link of a pointer to an external constraint.
- `short-doc-comment` applies only with `[comments] max-doc-lines` or `max-package-lines`, because no default limit fits
  the doc comments of third-party code. A `rules` list with `short-doc-comment` and without a limit fails the check.
- `code-slop writing` and `check-messages` skip a source file that a generator marks, as `check-comments` does.
- `numbered: false` on an `adr` entry turns off `decision-records-numbered-without-gaps` for records named by their
  date, such as `20260101-name.md`.
- The hook runs `check-comments` after an edit also when `[writing] kinds` holds `comment` without
  `[comments] languages`, as `docs/design.md` states, so the writing rules for comments give feedback.
- `runner-skips-test-form` takes the type of an expression body from its last call, also in the lambda of `with`, so
  `assertEquals` no longer gives a finding.
- The new candidate detector `Junit5UnknownReturn` reports a call of an unknown type, such as a helper.
- The AssertJ detectors take a call for an AssertJ entry point only when the imports resolve its name to AssertJ, so
  a helper such as `assertThatStatusIs` and `MatcherAssert.assertThat` no longer give a finding.
- `repeats-production-text` ends an operand of `==` at the end of its statement, at a line break outside brackets, and
  at the `and` of Python, so the literals around a Python `assert` are no longer compared text.
- `repeats-production-text` reads the condition of a Python `assert` as compared text, without the message after its
  comma, and a check of absence such as `not in` in it. A Python `assert` is not a call.
- For a shell assertion that no framework declares, `repeats-production-text` compares the first two arguments, so
  the message of a helper such as `assert_eq` does not give a finding.
- `repeats-production-text` compares every argument of a bats-assert assertion.
- `repeats-production-text` leaves Python docstrings out of the production text, as it leaves out the comments of the
  other languages. A language adapter declares them with `docstrings`.
- The scanner skips the Python packages that a project vendors or installs, such as `_vendor`, `site-packages`,
  `.venv`, and `.tox`, so a full scan no longer fails on the tests of a vendored package.
- An exemption comment covers the whole statement after it, such as a Go `if` with a condition that starts with a call
  and spans several lines, and in Python the indented block of a statement that ends with `:`.
- `tests-copied-production-function` finds the body of a Python function by its indented block, so a change of
  another function in the file no longer changes its hash.
- The scanner checks the tests of Python with the rules of every language, as the README now says, and skips the
  tests of Lua, because no detector reads busted assertions. A language adapter declares this with `scanned`.
- `sets-unit-configuration` finds an exported timing field of an unexported field of the unit, such as
  `c.httpClient.Timeout`, whatever that field is called, instead of only `c.http.Timeout`.
- `catalog --check` refuses the names of the repositories of `[catalog] repositories` in a general rule, and the
  rationale of `sets-unit-configuration` no longer names a repository.
- The Bats profile applies to a file with `@test` or a `bats` shebang, so a shunit2 test no longer gets the Bats rules
  and advice, such as `ignored-check-status` on `[ -f a ] && [ -f b ]`.
- `weak-assertion-of-known-value` finds Spring status matchers, such as `is2xxSuccessful()`, with the new detector
  `SpringWeakStatus`, also without AssertJ, and the AssertJ profile no longer lists them.
- `boundary-from-production-constant` finds a constant by a limit word anywhere in its name, such as
  `NAME_LENGTH_MAX`, but not a string, and `prefixes` adds to `MAX_` and `MIN_` instead of replacing them.
- `repeats-production-text` counts words in every writing system, and two characters as a word in one without spaces,
  such as Japanese, so a text in Cyrillic reaches `min-words`.
- `skip-without-reason` accepts the reason of a disabled test in any writing system.
- `fixed-sleep` in XCTest takes `Task.sleep` in a child task of a task group that takes the first result with
  `next()` and then calls `cancelAll()` for the deadline of a wait, not for a fixed wait.
- `repeats-production-text` reads `expect(screen.queryByText(x)).not.toBeInTheDocument()` of Testing Library as a check
  of absence. The Jest and Vitest profiles list the queries and the matcher in their new table `[searches]`.
- `change-weakens-test` finds a threshold in a build file by the path of its keys, also in an XML element such as
  `<minimum>`, a nested key of JSON or JavaScript, and YAML, and `thresholds` of `[diff]` lists the keys of nyc.
- `skip-without-reason` finds `@Ignore` of kotlin.test, and `checks-calls-not-outcome` finds the bounds `atLeast` and
  `atMost` of Mockito and MockK and a count of `.mock.calls.length` in Jest or Vitest.
- `broad-expected-failure` in testify finds a check for any error, also through `assert.New(t)` and a suite.
- `docs/design.md` lists the frameworks without a profile, such as pytest, Kotest, Mocha, and swift-testing, what the
  scanner does with their tests now, and the forms that the profiles miss.
- `repeats-production-text` no longer counts the files in a directory with a name that starts with a dot, such as
  a fake server in `.cursor`, as production code, as it leaves out the fixtures in `test` or `e2e`.
- `repeats-production-text` and `compares-incidental-prose` skip an asserted text that the same test supplies earlier
  outside every check, such as an input or the result of a stub, unless the text copies a production text.
- The new table `[doubles]` of the MockK, Mockito, and testify profiles and of the new gomock profile lists the stubs
  and the verifications of their test doubles, such as `On`, `EXPECT`, and `verify`. Their texts are not test inputs.
- `[tests.searches]` of `code-slop.toml` names the searches of the test helpers, with `calls`, `present`, and a
  `reason`, and a scan fails without the reason or on a wrong value. A search looks for the texts of all its arguments.
- A full scan prints the searches of `[tests.searches]` with their reason, and `change-weakens-test` reports each search
  that a change adds to the table.
- `repeats-production-text` reads a count of the results of a search compared with 0, such as `len(x) != 0`, `x.size`,
  `x.length`, `isEmpty()`, or `toHaveLength(0)`, as a check of presence or of absence.
