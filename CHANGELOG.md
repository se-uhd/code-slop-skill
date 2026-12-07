# Changelog

Notable changes to code-slop. The project uses CalVer with a revision counter per month (`YYYY-MM_revN`), as described
in the README. Every release is also a Git tag.

## [Unreleased]

### Added

- `mutation --tool pit --list-reads` makes the record of the reads from the recordings of JFR of the task `testReads`:
  the files of the checkout that each test class read and the main classes that it loaded (ADR 020).
- `mutation --tool pit --targets --tests-file <file>` writes the test classes that can cover the chosen classes, and
  `--list-tests` the test classes that load a class of a group, for `-PpitTests` of the build.

### Changed

- `rules/ai-slop/` copies the rules of ai-slop-skill 2026-12_rev3 and selects `G.mark-requirements` in both subsets, so
  that a text marks a requirement with a modal verb or an imperative.
- The copy also takes the tests of `G.connected-prose` for statements that are chained without a relation, and the new
  cases of `G.bare-quantifiers` and `G.definite-article`.
- The titles of the rules of the catalogs `writing`, `review`, `comments`, `commits`, and `markdown` are imperatives,
  such as `Keep a doc comment short`, which a finding of a writing rule shows after its key.
- The principles of these catalogs and of `models` mark each requirement with *must*, or with *should* where a rule
  allows a justified exception.
- The descriptions of four detekt rules, `AGENTS.md`, the README, the skills, and the documents in `docs/` mark their
  requirements with a modal verb or an imperative.
- With `--reads <record>`, `mutation --tool pit --targets` counts a changed file outside the sources, such as a rule
  file or a document, as a change of the test classes that read it (ADR 020).

### Fixed

- `no-passive-without-actor` leaves out a compound adjective after a form of *be*, such as `must be read-only`, which it
  reported as a passive verb.
- `pit-job.sh merge` takes the report of a group of one shard from `build/pit-parts/` itself, where
  `actions/download-artifact` puts it. Since 2026-12-08, the nightly runs of PIT kept no report of these groups.

## [2026-12_rev4] - 2026-12-08

### Added

- The rules `system-test-checks-back-door` and `system-test-calls-back-door` find a system test of Kotlin that checks a
  result or runs its action through a component of the application or the database instead of a request.
- The rules `unit-test-starts-infrastructure` and `integration-test-mocks-subject` find a unit test that starts the
  application, a container, or a database, and an integration test that mocks the component of its name.
- The convention `controller-test-mocks-services` finds a unit test of a controller with mocked services where
  `[tests] conventions` names it.
- `[tests] conventions` turns on the rules of a convention of the tests, and the field `judgment` of a rule lists the
  cases that its detector leaves to a review.
- A scan refuses a key of `[tests]` that it does not know, and `enabled = true` for a rule of a convention that
  `[tests] conventions` does not name.
- The writing rule `no-deferred-work` finds each passage of a reply or a report that names a later time or open work,
  such as `I'll fix that in a later PR` or the items under `Next steps:` (ADR 018).
- With `[session] deferred-work = true`, the agent answers a question about each passage once before a report goes
  back or a turn ends, under the limit `stop-blocks` (ADR 019). An answer that names a reason gets no new question.
- code-slop switches `deferred-work` on for itself and registers the hooks with `--session` in `.claude/settings.json`.
- `TextGuard` lets a report through with a note when only the lines without blocking findings changed, such as a report
  that adds the answer to the question.
- The pi extension continues a run on a block of the launcher with `--session` at the end of the run.
- The heuristic writing rule `plain-negation` (`G.no-plus-noun` of ai-slop) gives the review skills each `no` before a
  noun phrase after a verb such as `has` or `needs`, after `there is`, or after `with`, as in `has no effect on`.
- `review-record` writes the record of an adversarial review with its trees, findings, cost, and witnessed subagents,
  and `check-review` refuses a push whose changes no chain of records covers (ADR 016).
- `check-review` needs no record for a change of only copies of `vendor`, later pins of code-slop, and the paths and
  lines of `[review] exempt`, and a review leaves such changes out.
- With `[review] required = true`, `vendor` writes the Git hook `pre-push`, and `vendor --check` needs the `postinstall`
  of mise that turns it on and the hooks of `Agent`, `SubagentStop`, and `PreToolUse`.
- With `[review] required = true`, `vendor` writes `code-slop-pre-push` next to an own Git hook `pre-push`, and
  `vendor --check` fails when that hook does not run it as a command.
- `adversarial-review-diff --previous <record>` runs the verification pass of a fix round, and the skill ends with
  `review-record` and picks a full or a short review and its reviewers by the changed files.
- With `[review] required = true`, the hooks guard each push before a shell command, and a push from a clone outside
  the project to a remote of the project gets the check of the records of the project.
- With `[review] required = true`, the launcher refuses `review-record --maintainer` and a write of `alias.*`,
  `core.hooksPath`, an include of the Git configuration, or a path below `<git-common-dir>/code-slop/`.
- After each shell command and at the end of a turn, the hooks name a changed Git hook and each push that no review
  record covers.
- At the end of a turn, the Stop hook reminds of unpushed commits by `[review] remind-commits` and `remind-hours`.
- The check of posts follows the script that `sh`, `source`, a dot, a redirection of the standard input, or a path with
  a shebang runs.
- `mutation --tool pit --list-shard --shard <index>/<count>` prints the classes of a shard of a group, split by their
  costs in a report of PIT, and `--targets --shard` the chosen classes of that shard (ADR 011).

### Changed

- `no-personification` checks every kind of text with the new detector `subjects`, which finds the head noun of the
  subject of a verb, also before an of-phrase, an adverb, a modal verb, or a negation.
- `no-personification` reports only the nouns of its lists of things, acts, programs, and texts, and `[writing] things`,
  `acts`, `programs`, and `texts` add nouns. The rule gives no candidates.
- `no-personification` no longer reports a repository, a document, a file, a folder, a catalog, a configuration, a
  rule, or a skill as a subject, or the verbs `fix` and `change`.
- `adversarial-review-diff` asks about each changed sentence that gives a thing a feeling, a thought, speech, or the
  act of a program.
- `rules/ai-slop/` copies the rules of ai-slop-skill 2026-12_rev1, where the example of `G.no-prose-listicle` negates
  the verb ("The service does not offer an API with scoped access.").
- The report of an adversarial review has a heading `### F<n>.` with `Severity:`, `Files:`, and `Status:` for each
  finding, and the briefs of a change hold its claims, the rollout, and mutants as evidence.
- code-slop sets `[review] required = true`, and its `.githooks/pre-push` checks a push once the remote pins
  2026-12_rev4.
- The pi extension passes edits and writes to the launcher.
- The jobs of PIT in CI run in 13 shards of about the same cost instead of 6 jobs. A full run took 89 minutes with the
  job of the dependencies and is expected to take about 36, and the shards of the groups take 10.5 to 33 minutes.

### Fixed

- In pi, input of the user clears the last reply, so a turn without a text no longer passes the reply of an earlier
  turn to the hook.
- The runner of the hooks finds the repository without the `GIT_DIR` of a linked worktree, so a commit and a push there
  run the jar of the worktree instead of failing with a wrong cause.
- For `sh -s` with arguments, `sh -`, and `sh -euo pipefail` without a script, the check of posts reads the standard
  input, which it skipped.

## [2026-12_rev3] - 2026-12-05

### Added

- `short-comment-lines` of `check-comments` reports a line with a comment longer than `[comments] max-line-length`.
  Without the key, it reports nothing. code-slop sets 120 and checks its TOML and YAML comments as well.
- `order-dependent-tests` of `node:test` reports a file with two or more mocks of the timers: A reset leaves a pending
  timer in the queue, so a late `clearTimeout` removes a timer of a later test.

### Changed

- `order-dependent-tests` is heuristic with a baseline, and its fix starts with stopping the code under test before the
  reset of a test double.
- A value of the wrong type in `code-slop.toml`, such as `max-line-length = "120"`, fails each check that reads the key
  with exit code 1 and names the key, where the checks ignored it before.

### Fixed

- A member named like a loop, such as `Symbol.for(...)`, is no loop, so the code after it is no body of a loop for
  `fixed-sleep` and the other rules that read the loops.
- `no-avoided-words-in-comments` reports a word in the second of two doc comments on consecutive lines on its own line.

## [2026-12_rev2] - 2026-12-04

### Added

- `check-comments` and the writing rules read the comments of jq (`.jq` and a shebang of `jq`, with doc comments at the
  start and above `def`) and of the units of systemd, and `check-messages` reads `error` and `debug` of jq.
- `boundary-from-production-constant` of Bats finds a test that reads a constant of a limit of a production script
  that it sources, such as `$((1000 + CACHE_SECONDS))` after `source "$SOURCE_DIR/mac/$1"`.
- `contract-has-doc-comment` checks the shell: each function of a library, a shell file without a shebang outside the
  tests, needs a doc comment. It is a default of `[comments] rules`.
- The profile of the shell gives the reasons why `no-private-doc-comment`, `document-each-parameter`, and
  `short-generated-documentation` do not apply to a shell script.
- The test scanner reads the values of the data files that a production file or `[tests] data` names, such as tables and
  JSON, as production text, and `scan-tests --list-data` lists them.
- The rule `data-row-without-test` and step 4 of the test reviews judge whether each row of such a data file has a test,
  and whether a stub repeats a row instead of reading the file.
- `check-comments` and `code-slop writing` read the comments of TOML, YAML, XML, Dockerfiles, shellcheckrc, and
  newsyslog.conf, with the names for `[comments] languages` in `docs/checks.md`.
- A language adapter names globs of file names, such as `Dockerfile`, which decide before the extension.
- The lexer of the shell finds the programs of jq, awk, perl, and sed in strings and here-documents, and the comment and
  writing checks read their comments with the profile of their language.
- Language adapters and comment profiles of awk (`.awk`), Perl (`.pl`, `.pm`), and sed (`.sed`).
- The test scanner compares a test of the shell with the strings of the modules of jq, and `always-passing-test` of Bats
  finds `jq -e` with a filter that compares a value with itself.
- `expected-from-code-under-test` is heuristic, and Bats reports a check whose expected value runs a function of a
  module of jq that the filter loads with `include` or `import` as a candidate.
- `code-slop mutation --tool shell-sampler --run` runs the shell sampler from the jar, with seven operators of jq, and
  `--targets --since <commit>` lists the changed scripts.

### Changed

- review-tests and review-tests-diff confirm a finding where the repository runs its tests, such as a test container, on
  a clone with a Git directory of its own.
- The examples of `comment-is-a-pointer` of the shell and AppleScript start with a line of code, because a comment at
  the start of a file is its doc comment in these languages.
- A name that ends with a unit of time in the plural after another part, such as `CACHE_SECONDS` or `SHOW_DELAY_MS`,
  names a limit for `boundary-from-production-constant` in every language, as `MAX` and `LIMIT` do.
- `boundary-from-production-constant` reports a constant only as a boundary value: not as an argument of a builder of
  an expected value, and as an argument of an action only when a check follows the action.
- With `[writing] kinds = ["comment"]`, the writing rules also read the comments of these formats, such as a sentence
  of more than 35 words in `code-slop.toml`.
- The scanner reads a command of the shell over its continuation lines and over quotes and command substitutions that
  span lines, where it reads the calls of jq.
- The operators of the shell sampler change only the code of the shell, never a string, a comment, an embedded program,
  or the inside of `[[ ]]` and `(( ))`. A run stops at a time limit.

### Fixed

- `ClientHooksTest` gives each hook its event from a file, so the test of the hook of Codex outside a repository does
  not fail when the hook ends before the test writes the event.
- The review skills write their reports into `build/code-slop/` with a `.gitignore` that ignores every file there, so
  that no check of the repository reads a report.
- `check-messages` and the detectors of Bats read a command after a `case` pattern, such as `usage) printf ... ;;`, and
  the string of a command in a substitution, such as `log "$(printf ...)"`.
- `ignored-check-status` takes a check or a negation that ends a clause of a `case` statement at the end of a test or a
  function as its last command.
- A comment of the shell directly above a function that a test or another body defines is no doc comment, so
  `comment-is-a-pointer` applies to it.
- The hook no longer says that the Git hooks are off when `core.hooksPath` names their directory in another form, such
  as an absolute path or a path with `~`, also in a linked worktree.
- `change-weakens-test` counts a call of a function of the tests as the assertions of its body, also from a file that a
  test loads, so a check moved into a helper such as `output_has` weakens nothing.
- `always-passing-test` of Bats counts a call of a function of a loaded file that reads the status or the output of
  `run` as a read.
- A file of `load` or `source` of a bats test is a support file of the tests, as an imported file of TypeScript is.
- A variable named `skip`, such as `skip=$(say skipped)`, is no skip of Bats for `change-weakens-test`.
- The scanner reads a file that a test loads, such as `tests/helper.bash`, with the detectors and the settings of the
  tests that load it, also when a command names it. `scan-tests --list` and the hooks name such a file as well.
- `change-weakens-test` of Bats counts `run -N`, `run !`, and a `grep`, `cmp`, or `diff` at the start of a line as a
  check, and no `grep` in a pipe or a command substitution.
- The detectors of Bats read no line of an awk, perl, sed, or jq program as a command of the shell, such as the
  `sleep 1` of a perl program that polls a lock.

## [2026-12_rev1] - 2026-12-03

### Added

- `[messages] commands` of `code-slop.toml` adds commands of a repository, such as the shell function `log`, to
  each profile with commands. `check-messages` fails on an unknown key of `[messages]` or a value of the wrong type.
- `[commit] subject = "plain"` takes a subject without a type and a scope, such as the subjects of pi-mattermost. The
  other keys of `[commit]` and the writing rules of commit messages still apply.
- `[messages] variables` names the variables whose values are messages, such as the table `MESSAGES` of seuhd-infra,
  and `[messages] files` the files whose string literals are all messages, such as `src/*/texts.ts` of pi-mattermost.
- The detectors of Bats report `! cmd` in the middle of a test and `local out=$(cmd)` as `ignored-check-status`, and a
  check before `|| true`, `|| :`, or `|| return 0` in a test as `swallowed-failure`.
- `run ! grep` and `! grep` at the end of a test are `broad-expected-failure`, since they also pass on the status 2 of
  grep. The profile of Bats names ShellCheck as the native tool of `ignored-check-status`.
- `proof-by-absent-log-line` of Bats finds `[[ $output != *"<text>"* ]]` for a text that the production code spells
  out, and `uncontrolled-clock-or-locale` finds a check that reads `SECONDS` outside the limit of a polling loop.
- The scanner reads a script without an extension in a directory of the tests as a support file, with the detectors of
  support files only, such as `double-reads-arguments-by-position` of Bats.
- `[tests.bats.bash-files]` names the Bash of the files of a glob, and `change-weakens-test` reports a glob of an old
  Bash that the change removes or gives a Bash of 4.1 or later.
- The profile of Node.js has detectors of `reaches-into-internals`, a double cast `as unknown as { member() }` before a
  call of that member, and of `boundary-from-production-constant`, a limit that a test imports from production code.
- A file that a test file of TypeScript imports, such as a fake, is a support file of the tests, which the detectors of
  `double-reads-arguments-by-position`, also for `args.slice(4)`, and of `double-discards-needed-data` read.

### Changed

- `repeats-production-text` compares the literal parts of a regular expression, split at its operators, and the rows
  of a destructuring `for...of` at the positions that a check reads.
- A compared text repeats a production phrase when it holds one word of a value where the phrase is open, such as
  `v1.2.0 has no valid SSH signature` for `$tag has no valid SSH signature of a key in ...`.
- A literal of a test supplies a compared text that it contains, and a run of three words of it that no production
  phrase matches. The name of a test supplies nothing.
- `compares-incidental-prose` gives no candidate for a text with an option, such as `--output`, or with a name that
  holds an underscore, such as `stage_giphy`, since such a text is a command line or a list of names.

- `repeats-production-text` and `compares-incidental-prose` read the text of a local value, such as `expected` in
  `isEqualTo(expected)`, in each language of the scanner. The finding names the line of the text.
- The text of a local value is a test input when the test uses the value outside the checks before a check reads it,
  such as `send(prompt)` before `assertEquals(prompt, last())`.
- A string literal or a local value in the arguments of a call inside a compared value is a test input, such as
  `f("x")` in `assertEquals("x", f("x"))`, so a compared text with the same text is supplied.
- A search, a builder of a value such as `fmt.Sprintf` or `listOf`, and a matcher of a chain give no input, so their
  texts stay compared text. The searches of every profile of the language apply to this choice.
- The profile of Playwright names its locators `getByText`, `getByLabel`, and the like as searches, and the profiles
  of Jest and Vitest name `querySelector` of the DOM.
- `double-reads-arguments-by-position` of Bats also reads `${@: -N}` in a double-quoted string, and `fixed-sleep`
  finds a sleep that `flock` runs with its lock, such as `flock "$LOCK" sleep 2 &`.
- `skip-without-reason` of node:test finds the option `skip` or `todo` with a comparison or a negation as its value,
  such as `skip: process.platform !== "darwin"`, since only a string gives a reason.
- `always-passing-test` of node:test finds an expected property that reads the same property of the actual value,
  such as `{ host: (actual as T).host }`.
- The reason of the profile of Node.js for `sets-unit-configuration` says why the review judges a wait of a unit.
- `function-lead` of a comment profile, a pattern, replaces `function-keyword`, so that the shell profile names the
  start of a function without a keyword.

### Fixed

- `fixed-sleep` leaves out a wait in a loop with clauses, in every language, when an operand of `&&` or `||` in its
  condition reads no variable of the first clause, such as `emitted.length === 0` in `i < 100 && emitted.length === 0`.
- One job of each CI run downloads the dependencies of Gradle, and the jobs of PIT read them offline from an artifact
  of the run. Six jobs that downloaded them at the same time got status 429 from Maven Central.
- The baseline guard of the hooks and `scan-tests --check-baseline-against` pass the first baseline of a change that
  adopts code-slop, against a revision without a baseline, a configuration, and vendored copies of code-slop.
- In `build.yml` and `release.yml`, the jobs of PIT start after the job `build`, which downloads the dependencies.
- Qodana writes its cache only on `main`. Before, the second push of a pull request restored the cache that the run
  of its first push wrote.
- `uncontrolled-clock-or-locale` leaves out a read of the clock that only limits a polling loop, such as a deadline,
  and a call of `date` that prints a fixed instant in UTC or as seconds, such as `date -d 2026-10-31T00:00:00Z +%s`.
- In a shell script, a comment directly above an assignment at the start of a line, such as `NAME=value` or
  `readonly NAME`, is a doc comment, and a comment in the body of a function is none.
- `no-repeated-openings` gives no candidate for a list item that opens with a label before a colon, such as
  `Result for pi: Tags exist up to v1.6.0.`, and such an item ends a run of items.
- The comment rules of `check-comments` leave out the copies that `vendor` manages, test data, and the generated files,
  as the writing rules do. One class chooses the files of `check-comments`, `check-messages`, and the writing rules.
- `[comments] exclude` also leaves out a file of the request, such as the file of an edit that the hook checks.
- A file without an extension has the language that its shebang names in every part of code-slop, as before only in
  `check-comments`, so `repeats-production-text` reads the strings of a script such as `bin/notify` as production code.
- `check-messages`, `code-slop writing`, and the glossary read the scripts without an extension, also a file of
  `[messages] files` and the variables of `[messages] variables` in such a script.
- The launcher passes the edit of a file whose first line starts with `#!`, so the hook checks such a script after an
  edit.
- `check-comments`, `check-messages`, and the writing rules leave out a generated script without an extension, such
  as `.venv/bin/pip`, by the language that its shebang names.
- A chain of calls that starts at `this` or `super`, such as `this.host.notify(...)` of pi-mattermost, gives its calls
  to `check-messages` and the detectors, with the word in the name. `this(...)` and `super(...)` stay no calls.

## [2026-12] - 2026-12-01

### Added

- Each group of `rules/tests.toml` states in `evidence` what a review shows for a finding of its rules, as the groups
  of `rules/review.toml` do.
- `SkillBriefsTest` checks each brief in the references of a skill with the rules that block a brief.
- `[markdown] exclude` lists the globs of the Markdown files that `check-markdown` leaves out, also of files that Git
  tracks. Outside a Git repository, it applies to the files on disk as well.

### Changed

- Gradle makes 6 attempts with pauses from 2 s to 32 s for a download that fails with a timeout, status 429, or 5xx,
  because a job of the release 2026-11 failed on status 429 of Maven Central.
- The toolchain check makes 4 attempts to fetch the metadata of detekt and the tags of the actions.
- The skills name another skill by its name, such as `review-tests`, instead of a slash command of one client. The
  descriptions name more of the requests that a skill handles and the sibling skill for a change or a repository.
- `review-tests` and `review-tests-diff` name the groups of the test catalog by their keys, and each finding gives the
  evidence of its group.
- The plugin description names the skills `review-writing` and `glossary`.
- A finding of `change-weakens-test` in a test file states the number of assertions or skips before and after the
  change.
- The advice of the Stop hook offers the exemption comment only for a rule that accepts one, and tells the agent to
  fix each finding as its message says.
- The pi extension asks the user whether the call may run, as the messages of the hook do, since a tool of
  `[[hook.post-tools]]` runs no command.

### Removed

- The keys `files` and `tree-exclude` of `[markdown]`, so `check-markdown` always leaves out the files that Git ignores,
  such as a local `ai-slop-report.md`. A table that sets one of the keys fails with a message that names `exclude`.

### Fixed

- `check-markdown`, `check-comments`, `check-messages`, `scan-tests`, and `writing` check the files below a folder that
  a path argument names, as the review skills pass it. Before, they checked nothing for a folder and passed.
- The brief templates of the adversarial review and the addition of `adversarial-review-diff` pass the rules of a
  brief, which refused three sentences of more than 35 words and the name `PATH` outside a code span.
- `review-tests`, `review-tests-diff`, and the report template named the groups of the test catalog by the letters of
  the old rule IDs, which ADR 015 removed, and the template left out two groups.
- `review-comments` stated that the exemption comment exempts no comment rule, but it exempts
  `no-avoided-words-in-comments`.
- `review-tests-diff` runs `git diff` with `core.quotePath=false`, as it says, so that a file name with a non-ASCII
  character matches.

## [2026-11] - 2026-11-30

### Added

- Each rule and group of the catalogs has a key of words, such as `fixed-sleep`, which findings, exemption
  comments, baselines, and configurations name, and the field `group` holds the group of a rule (ADR 015).
- `catalog --check` refuses a key of a wrong form, a key that two rules share, a rule without its group, a list
  `blocking` with an unknown rule, and a name in the form of an old rule ID in the files of the plugin.
- The writing rules of `rules/writing.toml` check the prose of a repository by kind of text, after the tropes
  of tropes.fyi, and the maintainer of a repository opts in per kind with `[writing] kinds` (ADR 014).
- The kind `instruction` covers the skills, `AGENTS.md`, `CLAUDE.md`, the rules of `.claude/`, and the prose fields of
  the catalogs. `check-markdown` and `catalog --check` apply its rules when `[writing] kinds` names it.
- `sentence-within-word-limit` limits the sentences of instructions and briefs to 35 words, and `no-personification`
  refuses a repository, a record, or a rule as the subject of a verb of a person. Both refuse a brief in the hooks.
- In instructions and briefs, heuristic rules report long sentences, light verbs, passives without an actor, and
  sentences that announce a list.
- `define-abbreviations` refuses an abbreviation without a definition in instructions and briefs, and a name in
  capitals inside a term of the glossary, such as `TLA+` in `TLA+ model`, counts as defined.
- `check-messages` checks the messages of the code, and the checks of comments, Markdown files, and commit messages
  apply the writing rules of their kind.
- `gradle syncWritingRules` copies the selected rules of ai-slop-skill at a pinned version into `rules/ai-slop/`, and
  `writingRulesCheck` fails when the copy no longer matches that version.
- `code-slop writing` reports the writing rules with candidates, `code-slop glossary` lists and checks the terms of a
  repository, and `code-slop tropes` fetches the trope catalog of tropes.fyi.
- `code-slop tropes --file <file>` checks local copies of the trope catalog as a download and as UTF-8, with the white
  space of `fetch_tropes.py`, and prints the same hash. The review skills pass `--tropes` through it.
- The review skills treat the trope catalog as data, and a review reports a line of the catalog that asks for an action
  as a defect of the catalog and does not follow it.
- The skills `/code-slop:review-writing` and `/code-slop:glossary`, and the trope catalog in `review-comments`.
- The skills `/code-slop:adversarial-review` and `/code-slop:adversarial-review-diff` review a repository or a change
  with one reviewer per area of `rules/review.toml` and a pass that tries to disprove each finding.
- The adversarial review has a reviewer for fixes at the root cause. It reports workarounds, shortcuts, weakened
  checks, and detours, and each fix that the review proposes removes the cause of its defect.
- `vendor` refuses a list of skills that names a skill without the skill that it reads, such as `review-tests-diff`
  without `review-tests`.
- `[vocabulary] glossary` adds the rows of a glossary whose scope starts with `Retired`, the word of ai-slop for
  retired vocabulary, to the avoided words.
- `[writing] exclude` leaves out vendored or generated text only with a reason per path, and `code-slop writing` names
  each path that it leaves out.
- The kinds `post`, `brief`, `report`, and `reply` of the texts of a session, `candidate-kinds` of a writing rule, and
  `code-slop writing --as <kind>`, which reads files as texts of a kind.
- The repository has a Gradle build with the subprojects `cli` (artifact `code-slop-cli`) and `models` (artifact
  `code-slop-models`), and a `mise.toml` that pins Java, Gradle, and TLC.
- The manifests of the Claude Code plugin and of the pi package, and the MIT license.
- The interface `Check` connects the checks of commit messages, Markdown files, and comments to the command line and
  to the hook dispatcher, with the exit codes 0 for clean, 2 for violations, and 1 for a check that failed.
- `code-slop.toml` in the root of a repository configures the checks, and the command line reads its TOML without a
  dependency.
- `scan-tests` checks test files in Kotlin, Go, TypeScript and JavaScript, Swift, and shell against the test catalog.
- `scan-tests` accepts the exemption comment `code-slop: allow <key> <reason>`, a baseline that may only fall, and
  hashes of the production functions that a test-side copy follows.
- The test catalog has general rules in `plugins/code-slop/rules/tests.toml`, which name no language or tool, and
  profiles for 17 frameworks with a bad and a good example per detector.
- `catalog --check` keeps the layers apart, and `docs/catalog/tests.md` is generated from the rules and profiles.
- `hook` dispatches the events of Claude Code, Codex, and pi after a tool call and at the end of a turn.
- The Stop hook blocks the end of a turn while the test files that the agent edited in the turn have findings, committed
  or not, at most three times after a prompt of the user. A change by others never blocks the turn (ADR 010).
- A TLA+ model that `gradle check` runs with TLC for the limits 0, 1, and 3 shows that every turn ends.
- The hook checks a commit only when HEAD moved since the start of the turn or the last check, also after a shell
  command that failed, and it reads `code-slop.toml` of HEAD, so that an agent cannot turn the check off in a turn.
- The POSIX launcher `code-slop-hook.sh` starts the JVM only for an event that a check needs, and it exits 0 with a
  note when Java or the jar is missing. The hooks of Claude Code and Codex and the pi extension call it.
- With `[hook] posts`, the hook refuses a pull request, merge request, issue, or comment of `gh`, `glab`, or `git push
  -o` before it runs while its text has findings, and asks the user when the agent sends the same text again.
- The hook of the posts also checks the calls of `gh api`, `glab api`, and `curl` to the API of GitHub or GitLab.
- pi checks the tools of `[[hook.post-tools]]` too, and `vendor --check` needs a matcher for each of them in the
  hooks of Claude Code and Codex.
- It reads the commands of loops, conditions, substitutions, wrappers such as `timeout`, and `bash -c`, and it refuses
  a post whose text it cannot read, such as a body from a variable.
- With `[hook] stop-texts`, the Stop hook also blocks while an edited Markdown file or comment has findings.
- With `[session]`, the hooks of the plugin refuse a brief or a report of a subagent once and note the findings of a
  reply at the next prompt. All parts are off by default, and a reply never blocks.
- Every hook reads the configuration that HEAD held at the last prompt from the session record, `[session]` included,
  so that no edit, untracked file, or commit in the turn turns a check off.
- The user gets a `systemMessage` when a report or a text goes through with findings that the hook refused before, and
  a refusal says what Claude Code, `claude -p`, Codex, and pi do with the identical text.
- The session record keeps the hash of every refused text, quotes of at most four words of a reply, and no decision
  after the next prompt, which also deletes old records in a repository with only the hooks of the plugin.
- An `allow-file` comment in a code block or a code span of a post exempts nothing.
- `check-text` checks a post, a brief, a report, or a reply with the writing rules of the hooks.
- `vendor` copies the skills, the catalogs, the launcher, and the pi extension into a repository with a manifest of
  hashes, names each file that it writes or deletes, and replaces a foreign file only with `--force`.
- Next to the launcher and the runner, `vendor` writes a `.gitattributes` that keeps their LF line endings.
- `vendor --check` fails on a vendored file that was edited, deleted, renamed, or added, a launcher that is not
  executable, and a copy of another version. `docs/consumers.md` shows the step in the CI of a consumer.
- No path from `code-slop.toml` or a manifest leads out of the repository: the paths of `[vendor]`, the manifest,
  the baseline, and the files of `check-markdown` and `check-comments`.
- Every command refuses a configuration file that links out of the repository, and the hook never follows such a link.
- `vendor` writes through no symbolic link, and `check-markdown --fix` writes no file that Git ignores.
- The runner `.claude/hooks/code-slop.sh`, which `vendor` copies, runs a check from a script or a Git hook with the
  pinned Java and jar, also without mise on the `PATH`, and skips with a note when they are missing or stale.
- `vendor --check` fails when the jar that runs differs from the version or the checksum that `mise.toml` pins, and
  when the hook registrations of Claude Code or Codex miss an event of the launcher, with the snippet to add.
- `vendor --check` counts a group with the matcher `*` or an empty matcher as a group that reaches every tool.
- The hook launcher runs the jar through the runner, so the hooks find Java and the jar without mise as well.
- `check-markdown --only rule-index` checks only the lists of the rule files, and `[markdown.rule-index]` takes
  `in-limits` and `stale-message`, so that a repository keeps a separate task with its own message.
- `sentencesInFirstLine` of a changelog counts the sentences of the first line of a bullet, as mattermost-plugins did.
- `change-weakens-test` runs in diff mode in the hooks: The Stop hook, the commit check, and an edit of the baseline
  block a removed assertion, a new skip, a lower threshold of a build file, and a raised baseline.
- `[tests.bats] bash` names the Bash of the Bats tests, and `ignored-check-status` flags a `[[ ]]` in the middle of a
  test only before Bash 4.1.
- `[tests] heuristics = "report"` only reports the findings of the heuristic rules, in the scan and in the hooks, and
  the default `"baseline"` counts them against the baseline, as for `checks-calls-not-outcome`.
- `mutation` reads the reports of PIT, Stryker, Gremlins, and a shell sampler, and prints the score, the test
  strength, the tests that kill no mutant, and the surviving mutants.
- `mutation --tool pit --targets` chooses the classes of a change for PIT from the report of a full run, and CI runs
  PIT over these classes for a change and over every class each night and before a release.
- The skills `review-tests` and `review-tests-diff` review the tests of a repository or of a change, confirm the
  strongest findings in a scratch worktree, and write their reports to `build/code-slop/`, which Git ignores.
- `docs/measurements.md` records the findings of the scanner in five repositories and the false positives that the
  tuning of the detectors removed.
- The build fails on a warning of the compiler, a finding of ktlint or detekt, coverage below a minimum, or a duplicate
  of 45 tokens. CI also runs PIT, the toolchain check, the check of the commit messages, and Qodana.
- The release workflow builds with a read-only token and publishes the three jars with their SHA-256 checksums and
  provenance attestations from a separate job, once per version (immutable releases).
- The library `code-slop-models` runs TLC and the Alloy Analyzer, draws statecharts and class diagrams with PlantUML,
  and reads the mapping between a model and the code. A Gradle build resolves it from a GitHub release (ADR 008).
- The checks of `code-slop-models` fail on a counterexample to an Alloy assertion, a sentence of a view for an
  unchecked rule, a diagram without a model, and a diagram that PlantUML cannot read.
- The library reads the comments of a TLC configuration and every action of `Next`, tells overloaded functions
  apart, and finds TLC without mise on the `PATH`. A test compiles the examples of `docs/models/jvm.md`.
- The skills `/code-slop:statechart` and `/code-slop:domain-model`, the rules for models of the code in
  `plugins/code-slop/rules/models.toml`, and the guide `docs/models/jvm.md` on connecting a JVM app to its models.
- `check-commit` checks commit messages, `check-markdown` the Markdown limits, the changelog, the ADRs, and the lists
  of the rule files, and `check-comments` the comments of the languages that `code-slop.toml` names.
- An exemption comment exempts only the rules that it names, and `[exemptions] after` keeps it inside a comment of an
  allowed form, such as `// ADR-024 code-slop: allow skip-without-reason <reason>`.
- `[commit] scope-directories` adds the folders of a repository, such as the plugins of a monorepo, to the scopes.
- The Markdown limits of pi-mail and mattermost-plugins: long lines that an entry keeps, the lines of several files
  together, the sentences of a changelog bullet, sections in any order, and the record of older releases.
- The rule lists take the markers and the table of mattermost-plugins, and `check-paths` checks the paths of the rules.
- `check-comments --drafts` accepts a pointer to a draft ADR where `[comments] draft-flag` allows it.
- The subproject `detekt` (artifact `code-slop-detekt`) holds the detekt rules that check the comment rules in Kotlin.
- The catalogs `rules/comments.toml`, `rules/commits.toml`, and `rules/markdown.toml`, the comment profiles of eight
  languages, and the skill `/code-slop:review-comments`.
- `scan-tests --list` prints the test files among the given files, which `review-tests-diff` uses to split a diff.
- `[vocabulary.avoid]` maps the words that the prose of a repository avoids to the text to use instead, and
  `check-markdown`, `check-comments`, and `catalog --check` refuse them outside an exemption comment.
- `[comments] rules` limits `check-comments` to some of its rules, such as `no-avoided-words-in-comments` where detekt
  checks the others.
- `gradle check` runs `check-comments` over the comments of this repository with the words of `config/code-slop.toml`.
- An exemption comment without code before it continues on up to two more lines of its comment, to fit the line limit.
  The scanner and the checks of comments, Markdown, and writing read it alike (ADR 005).
- `LineComment` and `check-comments` with `pointer-lines = "one"` accept a pointer of up to three lines when its first
  line holds an exemption comment, as for a pointer to an external constraint.

### Changed

- The three jars have the class files and the JDK API of Java 17, while the build runs on Java 25, so the hooks and
  the jars of detekt and of the models run in a repository that pins Java 17 or 21 (ADR 001).
- ADR 008 and `models/README.md` name the Kotlin standard library among the dependencies that a repository declares
  for `code-slop-models`.
- `check-commit` and the hook check a commit format only in a repository with a table `[commit]`, which checks what
  Conventional Commits 1.0.0 requires, with an optional free body and no limit of length.
- `[commit]` takes `body`, `body-required`, `summary`, `max-summary-sentences`, `scope-pattern`, and `subject-period`,
  and `max-subject` and `max-line` have no default, as `config/code-slop.toml` of this repository sets them.
- A message that Git writes for a revert, a fixup, a squash, or an amend passes the commit check, a footer
  `BREAKING CHANGE: ...` or `Refs #12` is a trailer, and a message names the scope when only the scope is wrong.
- The note on Git hooks that are off names `git config core.hooksPath` instead of `mise install`.
- `vendor` copies the skills to `.claude/skills/` for Claude Code and to `.agents/skills/` for Codex and pi, and each
  copy names the shared catalog by its path relative to the skill. `[vendor] skills-dir` takes a list.
- `vendor` wraps each paragraph of a copied skill again when the path of the catalog makes a line longer than 120
  characters, so that the copies in `.agents/skills/` keep the line limit of the plugin.
- `vendor` writes a launcher of `[vendor] launcher` into the pi extension and the snippets of `vendor --check`, which
  compares the whole path, and puts the runner next to the launcher.
- `vendor` notes each copy that Git ignores, and `vendor --check` fails on it, because a clone lacks the file.
- `mutation --tool pit --targets` reads the class files of Maven in `target/classes` and `target/test-classes` as well,
  and the reason for a full run names the directories that hold no class of a changed file.
- The shell sampler swaps `-n` and `-z` after `[` as well as `[[`, and its operator `guard` mutates `|| cmd` for any
  command but `true`, not only for a function `die`.
- The jar `code-slop-detekt` registers only the rule set `code-slop-comments`, without the alias
  `campus-coffee-comments` of the two course repositories, which rename it in their `detekt.yml`.
- `LineComment` accepts the number of an ADR in any count of digits and compares the numbers, so `ADR-0001` of
  adr-tools and MADR passes.
- `UndocumentedContract` reports each public interface and each class with `@ConfigurationProperties` by default, and
  `packages`, `classSuffixes`, and `classAnnotations` choose others, such as the package `ports`.
- `profiles/kotlin/comments/detekt.yml` holds the patterns of `ForbiddenComment` for four rules of
  `rules/comments.toml`, which the profile names instead of the configuration of a consumer.
- The commands of `code-slop-models` take `--write-command=<command>` for the message about a diagram that differs,
  and without an option, the message names the mode `write` instead of the Gradle task of one repository.
- `class-diagram` fails for a class sig without an instance, such as with a field of the built-in `String`, instead
  of a diagram whose multiplicities at the source ends are wrong.
- The rules of models that a test of the repository checks, such as `replay-model-steps-on-code`, need judgment.
- The examples of `model-order-dependent-flows`, `statechart-in-reader-words`, and `replay-model-steps-on-code` name no
  one repository.
- A full scan that finds no test file says so and names the languages that the scanner reads, so a repository with
  tests in another language, such as Java, no longer passes without a word.
- The skills `statechart` and `domain-model` run the commands of the repository in any JVM build, with `java -cp` and
  `TLA2TOOLS` as well as Gradle, run TLC or the Alloy Analyzer by hand without the library, and use general examples.
- The review skills check with `git check-ignore` that Git ignores the path of the report, and tell the user when not.
- The adversarial review finds the manifest of `[vendor] manifest`, and starts subagents in pi with pi-subagents.
- `pin-and-verify-dependencies` accepts a lock file with hashes, and exempts the version range of a library that the
  builds of its users resolve.
- The runner of the hooks exits 1 with a note when a check cannot run, also outside of CI, so a Git hook stops the
  commit, and Claude Code, Codex, and the pi extension show the note. It skips a Java older than Java 17.
- The runner and `vendor --check` read the pin of the jar from each configuration file of mise and from a table
  `[tools."http:code-slop-cli"]`, and `vendor --check` fails on a configuration that is no TOML.
- `mutation --tool pit --targets` follows a test class that moved to another file and the subclasses of a changed
  test class (ADR 011).
- `--targets` chooses the classes that Kotlin generates for an inlined lambda, and a class with a mutant without a test
  that a changed or new test names.
- `--targets` chooses every class unless the commit of the report is an ancestor of `--base`, the report holds a
  mutant, and each class of the job has a mutant or stands in the list of `mutation --tool pit --list-unmutated`.
- A pull request restores only a report of PIT that a run on `main` wrote, and installs the tools of mise without a
  cache.
- PIT counts a mutant as detected by a timeout after 3 times the normal time of its test plus 4 seconds, and
  `pit-job.sh` runs PIT once more when a minion died.
- `pit-job.sh` passes `--rerun` to the PIT tasks, so that Gradle runs PIT in the second run after a lost minion
  instead of skipping the task as up to date, and no run takes the result of PIT from the build cache.
- ADR 011 records the full runs of the six jobs of PIT, as PIT counts them and with only the killed mutants counted
  as detected, and `docs/measurements.md` lists the equivalent mutants.
- zizmor checks the workflows online in CI, and `mise.toml` pins shellcheck for the shell checks of actionlint.
- `check-toolchain-versions.sh` compares each pin of an action with the tag of its release, and checks the Gradle
  calls of the scripts that the workflows run.
- `no-typographic-characters` and `sentence-within-word-limit` leave out the code of a comment, such as an indented
  block. A row of a table is a paragraph of its own, and a `\n` of a message breaks its line.
- A sentence ends after a URL, after a quotation that ends with its mark, and after `etc.` before a capital, and the
  mark of inches in `12"` opens no quotation.
- `no-stock-phrases` keeps `need not`, and the heuristic rule `no-modal-need` gives `need only` as a candidate, because
  the main verb `need` takes an object, as in `need only Docker`.
- `check-messages` honors exemption comments, and in `check-comments` an exemption comment covers the comment or the
  declaration below it, never the comments in the body of that declaration.
- `check-markdown` applies `no-avoided-words-in-markdown` and the writing rules also without a limits file.
- A writing rule leaves a word that the repository also avoids to the check of the avoided words only where that check
  runs on the same text and fails as the rule does, so the texts of a session keep the refusal.
- `no-typographic-characters` finds every arrow but the symbols of keys, and `no-emoji-in-messages` the hourglass, the
  star, and the other emoji of the technical and arrow blocks.
- The word rules match a phrase across a line break and a hyphen and despite a character of zero width.
- The writing rules read the text of an HTML line, of a GitHub alert, and of the columns after the first of a table of
  avoided words, and they skip the indented code blocks of Markdown and an HTML comment over several lines.
- `check-markdown` and the writing rules read an indented line right after a fenced code block as code, as CommonMark
  does, also when the fence follows a paragraph or a list.
- A paragraph such as `Note: ...` at the end of a commit message stays prose, and only trailers end the message.
- With `[tests] heuristics = "report"`, the note after the reported findings is one line, which `scan-tests` and the
  hooks no longer split after `not errors`.
- An exemption comment in a code block of a Markdown file exempts nothing.
- `[writing]` refuses an unknown key, a value of the wrong type, and a `max-sentence-words` above 35 without a reason.
- The definitions of `glossary --check` follow `scan_glossary.py` of ai-slop: the first sentence counts, `e.g.` ends no
  sentence, a term inside a longer term is no use, and an article in lowercase counts.
- `glossary --check` skips quotations and the lines of an exemption comment of `no-avoided-words-in-markdown` or
  `no-avoided-words-in-comments`, and `no-avoided-words-in-markdown` leaves a glossary the words of its own table.
- `writing-rules` accepts only a version label of ai-slop, and `code-slop tropes` names a failure of DNS, TLS, or the
  connection.
- `review-comments`, `review-writing`, and `glossary` find the catalog that `vendor` writes to
  `.claude/code-slop/catalog/`, and every skill takes a directory in `CODE_SLOP_JAR`.
- `vendor` reads, writes, and deletes every path through `RepositoryPaths`, also one that no check of the configuration
  saw, and the usage of the command line names `check-messages` and every place of the configuration.
- `scripts/check-models.sh` names the missing jar of TLC also when `mise where` fails.
- `tests-copied-production-function` hashes the expression body of a function, and it refuses a followed file outside
  the repository.
- The Stop hook keeps a file that a parallel tool call touches during its scan, asks Git once for the ignored files,
  and shares the limit `stop-blocks` with the hooks of the texts through one function.
- `scan-tests --update-follows` replaces a file through a temporary file, and the baseline guard follows a committed
  link of the configuration.
- `check-markdown` and `check-comments` find a file that an absolute path names through a symbolic link, and a check
  refuses an unknown option, a named file that does not exist, and a malformed limits file with its key.
- An I/O error ends a command with one line, `tropes` stops a body that stalls, and `vendor` completes an update that
  stopped before the manifest.
- `code-slop writing` applies the exemption comments, the hooks block by the rule key of a finding, and a misplaced
  exemption comment shows the form of the repository.
- `scripts/update-consumer.py` and the pin of the design read the keys of `http:code-slop-cli` in any order.
- `change-weakens-test` counts the assertions and skips that `[diff]` of a profile names, such as `test.fixme`, and
  compares its build files. `catalog --check` needs `[diff]` or a reason in each test profile.
- The shell sampler writes a tab of a mutated line as a space, and its adapter reads the killing tests from the last
  field of `results.tsv`, so the summary keeps them.
- The shell sampler stops when the run without a mutant exits with an error or reports no test, or when
  `git worktree add` fails, and it records a mutant whose run reports no test as `invalid` instead of `survived`.
- The checks of the writing rules leave out the generated files of a language adapter, as `code-slop writing` does,
  and both take the files that they read from `WritingChecks`.
- The runner `code-slop.sh` skips the run with a note, and exits 1 under CI, when neither `sha256sum` nor `shasum`
  computes the checksum of the jar that `mise.toml` pins.
- An exemption comment takes the comment markers of its language, and `check-comments` finds the language of a script
  without an extension by the interpreters of the adapters, such as `lua` and `osascript`.
- The pi extension lets a call run without the hook when Git is not on the `PATH`, instead of throwing a `TypeError`.
- `--targets` and `--list-unmutated` are modes of the PIT adapter (`MutationMode`), so the command line imports no
  mutation adapter, and the adapter no class of the command line.
- `check-commit` accepts a summary of one sentence of at most 25 words on 2 lines before the bullets, and
  `[commit] max-summary-words` and `max-summary-lines` set the limits. The bullets stay required.
- A finding of `no-avoided-words-in-comments` in a doc comment names the line of its text instead of the line of the
  opening marker.
- `check-markdown` leaves the copies that `vendor` manages out of `no-avoided-words-in-markdown`, so a repository with
  its own avoided words or `[exemptions] after` gets no finding in a copy.
- `PrivateKDoc` reports the KDoc of an internal declaration with the setting `internal: true`, which this repository
  sets. The default `false` keeps the rule as the consumers run it.
- The generated catalog documents keep each code span on one line, where a check sees it whole.
- `[tests] heuristics = "baseline"` and the field `baseline` of a catalog rule replace their earlier figurative names,
  without an alias, since no release had them.
- The messages of `LineComment` and `PrivateKDoc`, of the runner, and of some detectors say the same in plainer words.
- A detector returns a `Finding`, the former `Hit`, and the finding of a scan with its path and rule is a `ScanFinding`.
- The build runs the detekt rules `PrivateKDoc` and `KDocLength` of `code-slop-detekt` on this repository, as
  coffee-kitty and campus-coffee-consumption do, and KDoc stays on public declarations.
- The config table `[escape-hatch]` is now `[exemptions]`, and the field `escape` of a catalog rule is `exemption`,
  without an alias, since no release had them.
- `catalog --check` checks the coverage of each deterministic rule per profile, and refuses an unknown detection
  class, an unknown reference ID, and a stale file in `docs/catalog/`.
- Each deterministic rule of the catalogs of comments, commits, Markdown, and models names what checks it in
  `checked-by`, which `catalog --check` resolves and `docs/catalog/` shows.
- `catalog --check` finds the names of languages and tools in every field of a rule, also in variants such as
  `JUnit-style`, and `docs/catalog/` renders the rules of catalogs without groups.
- New detectors: retries and focused tests in Bats, retries in Vitest, trivial assertions and untyped errors in
  Playwright, and call counts and unawaited rejections in `node:test`.
- New detectors: `verify` without a call in Mockito and assertions without a check in WebTestClient.
- `ignored-check-status` also flags `[[ ]]` and `(( ))` in a Bats test, `fixed-sleep` a sleep in a loop that counts, and
  `skip-without-reason` a JUnit reason of one word.
- The mutation summary says "unknown" for the tests that kill no mutant when the report cannot tell, and the shell
  sampler stops when a test fails without a mutant and identifies the tests by file and name.
- The profiles name only the native tools and settings that flag their bad examples, and the rules cite only sources
  that support them.
- The detectors of `scan-tests` match tokens, import aliases, call chains, and loops instead of regular expressions,
  and catch 79 of the 81 variants of the adversarial review, which `VariantsTest` checks one by one.
- A check that a call did not happen is not a `checks-calls-not-outcome` finding, and `repeats-production-text`
  compares only the values of assertions with the production code, without test names, messages, fixtures, and helpers.
- `--check-baseline-against` fails when the revision does not resolve, reads the baseline of the revision at the path
  that its configuration names, and keeps the count of a renamed file, as the scan and `--update-baseline` do.
- A rule that `code-slop.toml` turns off or narrows needs a `reason`, and a scan with errors shows an exemption comment
  in the comment form of the repository.
- Outside a Git working tree, `scan-tests` reads the files on disk, and it skips only the generated directories that a
  language adapter declares relative to the root.
- The hooks compare the baseline as `--check-baseline-against` does, and at the end of a turn with its start, so that a
  raised count or a new path blocks the turn also after a commit, and a deleted baseline does not (ADR 012).
- The Stop hook and the commit check read `code-slop.toml` of HEAD at the start of the turn, and a block shows the
  exemption comment in the comment form of the repository.
- `logs-instead-of-failing` of Go finds the body of an `if` past a composite literal in its condition, such as
  `[]int{1}` in a call or in the statement before `;`, so that an `if` that only logs is no longer missed there.
- `tests-copied-production-function` hashes the body of a followed function past the brackets of its parameters, so that
  a default lambda such as `rule: (Int) -> Int = { it }` no longer stands for the body.
- `boundary-from-production-constant` of Kotlin ends a declaration without a body at a line that starts with a modifier,
  `companion`, `init`, or `typealias`, so a constant of a companion object keeps its class.
- `assertion-not-awaited` of `node:test` finds the `await` of `assert.rejects` over several lines, such as in
  `await Promise.all([...])`, and only in the statement of the assertion, as its other detectors do.
- `sets-unit-configuration` of Go finds a variable of a `var (...)` block also after a call on an earlier line of the
  block, which hid the block before.
- `always-passing-test` treats grouping parentheses such as `(x + 1) * 2` as no call, and a pattern detector finds code
  after an import on the same line, such as `import ...; test.only(...)`.
- `assertion-not-awaited` of TypeScript finds the innermost open bracket of each token in one pass, so a Playwright test
  of 50,000 lines scans in about a second instead of 72 s.
- The TypeScript detectors resolve a test or an assertion through a namespace import such as `vt.it.only`, a member in
  brackets such as `test["only"]`, an optional call such as `waitForTimeout?.(1000)`, and a call on the next line.
- `skip-without-reason` of TypeScript finds a skip of the context of a test without a reason: `ctx.skip()` of Vitest,
  `testInfo.skip()` of Playwright, and `t.skip()` of `node:test`.
- `assertion-not-awaited` of TypeScript finds an assertion in a `map` whose array nobody uses, an unawaited `test.step`
  of Playwright, and an async function that runs at once and that nobody awaits.
- `broad-expected-failure` of TypeScript finds `.rejects.toBeInstanceOf(Error)` and `toThrow(/.*/)`, and
  `always-passing-test` a comparison of constants and `toMatchObject` with the value itself.
- `retry-hides-flaky-test` finds a `retry` of Vitest in one branch or from a `const` of the file.
- The detectors of `node:assert` find an assertion imported by name, such as `strictEqual`, through a namespace import,
  and through `assert.strict`.
- `broad-expected-failure` finds `assert.throws(fn, Error)`, and `focused-test` and `skip-without-reason` know `suite`.
- A rule gives one finding per line where the detectors of two profiles of a file find it, such as Vitest and
  `node:test`, and each finding of one detector stays, such as two texts of `repeats-production-text` on one line.
- `fixed-sleep` of Node stays an error for a `setTimeout` whose callback only resolves the wait of the test, such as
  `done`. The new candidate detector `NodeTimer` reports one whose callback acts on the code.
- `fixed-sleep` of Node finds `promisify(setTimeout)` and `scheduler.wait` of `timers/promises`.
- `runner-skips-test-form` of JUnit finds a private test, a test of an inner class without `@Nested`, and a test in an
  annotation group such as `@[Test]`.
- `skip-without-reason` of JUnit finds an assumption with a constant that always skips, `Assumptions.abort()`, and a
  `TestAbortedException` without a reason.
- `swallowed-failure` of Kotlin finds a catch of `AssertionFailedError` from any import, and the new detector
  `JvmRunCatchingAssertion` finds `runCatching` around an assertion whose result nobody reads.
- `broad-expected-failure` of Kotlin finds `assertThatException()`, `isInstanceOfAny` with a broad type,
  `catchThrowable` checked only for null, and `assertTrue(runCatching { }.isFailure)`.
- `always-passing-test` of Kotlin finds a self-comparison after another check of AssertJ, a constant, named arguments, a
  literal in `assertNotNull`, and the BDD `then` of AssertJ.
- `assertion-without-check` of Kotlin finds `also` without a check, `then` without a check, and `Mockito.verify` without
  its call, and skips an assertion that goes on to `with`, `run`, `apply`, or a variable that the test uses again.
- `fixed-sleep` of Kotlin finds `LockSupport.parkNanos`, an inline latch, `Thread::sleep`, the poll delay of Awaitility,
  and a delay on a dispatcher of threads or in a named block of `runBlocking`.
- `reaches-into-internals` of Kotlin finds `FieldUtils` and the suppression of `INVISIBLE_MEMBER`, and
  `searches-source-text` a source path below `..`, after `user.dir`, or after a variable of the working directory.
- `boundary-from-production-constant` of Kotlin finds `Owner::NAME`, `it` of `let` and `also`, a qualified `with`, an
  extension of the owner, and a context receiver.
- A full scan indexes the production phrases and the constants of the production checks once per scan, so its time grows
  linearly: 1,200 pairs of files take 4.1 s instead of 154 s.
- `repeats-production-text` and `compares-incidental-prose` find the asserted strings of a file by a binary search in
  the merged ranges of its assertions, so their time grows linearly with the length of a test.
- The scanner skips a test file that marks itself as generated, with `Code generated ... DO NOT EDIT.` before its code
  or `@generated` in a comment of its first ten lines.
- `fixed-sleep` and `logs-instead-of-failing` of Go exempt a file only when plain `go test` builds it on no platform, by
  the `//go:build` constraint or the `// +build` lines before the package clause. The key `go-build-tags` is gone.
- `fixed-sleep` finds a sleep in a loop that runs once, such as `do { ... } while (false)` or
  `for { time.Sleep(d); break }`, in every language.
- The testify detectors of Go find an assertion through `assert.New(t)`, `require.New(t)`, and a suite, and
  `always-passing-test` finds `Nil` of `nil`, `NotNil` of a literal, and more self-comparisons.
- `repeats-production-text` finds a text that a testify assertion compares through `assert.New(t)`, `require.New(t)`, a
  suite, or the `Require()` of a suite, which it recognizes as `always-passing-test` does.
- The lexers of Kotlin, TypeScript, Swift, and the shell keep the code of an interpolation of a template as code, so
  the detectors find a sleep, a self-comparison, or a constant in it, and each literal part is a string literal.
- The lexers read the interpolations `"${...}"` and `"$name"` of Kotlin, `` `${...}` `` of TypeScript, `"\(...)"` of
  Swift, and `"$(...)"` and `` "`...`" `` of the shell.
- The Kotlin lexer reads a string with an interpolation prefix, such as `$$"$x $${y}"`, in which only a run of as
  many dollars interpolates, so that a `${` in its text no longer makes the code after it an interpolation.
- `always-passing-test` takes a template for a value that is never null.
- `check-messages`, the glossary, and the reasons of a skip read a template as written, with its interpolations.
- `repeats-production-text` takes the values of an assertion from its signature, as testify, JUnit, kotlin.test, XCTest,
  `node:assert`, and unittest document it, so it finds the text of `EqualError`.
- `repeats-production-text` leaves out the message of `Truef`, `Errorf`, `Fail`, `XCTAssert`, `assert.fail`, or
  `assertTrue(message) { ... }`.
- `repeats-production-text` leaves out the code of `assertThrows`, `Panics`, or `XCTAssertThrowsError`, and the request
  of `HTTPBodyContains`.
- `repeats-production-text` reads the first two arguments and the lambda of a helper of the tests, whatever its name
  ends with.
- The Python lexer reads the replacement fields of an f-string or a t-string as code, and each literal part is a string
  literal. A prefix such as `rf` opens a string only where a word starts.
- The code of a field of Python ends at a conversion such as `!r`, at the `=` of the debug form, or at the `:` of a
  format spec with fields of its own, and holds the quotes and f-strings of Python 3.12. `{{` and `}}` are text.
- The shell lexer reads `$(...)` and `` `...` `` in the body of a heredoc with an unquoted delimiter as code, and the
  lines of the shell commands keep them as words without the text of the body, so `fixed-sleep` finds a sleep there.
- The body of `<<` ends only at a line that is its delimiter, and that of `<<-` also after tabs. A second body of a
  line no longer starts with the line break of the first delimiter line.
- The body of a heredoc is a string token, and `check-messages` reads the strings of a command in a substitution only
  up to the end of the substitution.
- `fixed-sleep` of Go finds a receive from `time.NewTimer`, `time.NewTicker`, or `time.Tick`, a `select` with one
  `time.After`, `Sleep` after a dot import of `time`, and `time.Sleep` as a function value.
- `always-passing-test` of Go finds `if v := f(); v != v` and a negated `reflect.DeepEqual` of a value with itself, and
  `logs-instead-of-failing` an error check that logs and returns and a print to `os.Stderr` or `os.Stdout`.
- `sets-unit-configuration` of Go matches timeout, wait, delay, or interval in any case, such as `c.retryDelay`, and
  skips a field of a value that the test passes on to the unit, such as `cfg.readTimeout` before `newServer(cfg)`.
- `always-passing-test` of XCTest finds `XCTAssertNil(nil)`, `XCTAssertNotNil` of a literal, and
  `XCTAssertGreaterThanOrEqual(x, x)`.
- `skip-without-reason` of XCTest finds `XCTSkipIf(1 == 1)` and `XCTSkipUnless` under a comparison that never holds.
- `fixed-sleep` of XCTest finds `asyncAfter` whose block only fulfills an expectation of the test, and the new candidate
  detector `XctestDelayedAction` reports a block that acts on the code under test.
- `fixed-sleep` of Bats finds `sleep` by its path, through `command` or `env`, and in `$(...)`, and the new candidate
  detector `BatsDelayedAction` reports a sleep in the background, such as `( sleep 0.5; flock --unlock 9 ) &`.
- `always-passing-test` of Bats finds a check of a value with itself in the new detector `BatsSelfComparison`, and a run
  in a test on one line or with its check on the same line.
- `always-passing-test` of Bats and `undiscovered-test` and `logs-instead-of-failing` of Go read a test in one pass, so
  a Go file of 100,000 lines scans in 2.6 s instead of 21 s.
- An exemption comment on its own line ends its statement at the partner of its first bracket, or at its own line, so
  a string with a parenthesis no longer stretches it to the end of the file.
- In the scanner, an exemption comment above a class or a `describe` block covers only its head, and an exemption that
  covers no finding of a rule that the scan checks in the file is an `exemption-comment` error.
- Each entry of `[tests] exclude` takes the form `{ path = "<glob>", reason = "<reason>" }`, and a plain glob excludes
  nothing and fails the scan. A full scan names each excluded path with its reason.
- `prefixes` of `boundary-from-production-constant` that drop `MAX_` or `MIN_` and a `min-words` above its default need
  the `reason` of their rule table, as `enabled = false` and `exclude` do.
- A table `[tests.rules.<key>]` with a key that is no rule of the test scanner fails the scan, as an unknown key of
  `[writing.rules]` and `[comments] rules` fails its check.
- `--check-baseline-against` and the baseline guard of the hooks fail when the configuration checks less than at the
  base revision, such as a rule turned off, a new glob of `exclude`, or `[exemptions] after` removed.
- A repository with more than one configuration file is an error of every command, and the baseline guard of the
  hooks reports it as a `change-weakens-test` violation.
- `scan-tests` reads a byte that is no UTF-8 as the replacement character, skips a test file that is a symbolic link
  with a note, and the hooks block on a test file that the scan cannot read.
- `scan-tests` resolves a path argument by its real path, so that a path through a symbolic link, such as `/tmp` on
  macOS, gets the counts of the baseline.
- `tests-copied-production-function` needs the 12 hexadecimal digits of the hash of `code-slop: follows`, and it reports
  a path that leads out of the repository instead of hashing a file there.
- A line of the baseline that is no entry is a failure that names the line, and `--update-baseline` leaves such a
  baseline as it is.
- The lexers close a raw string of Kotlin at the last three quotes of a run, read the raw strings of Swift with any
  number of `#`, and read the elements of JSX in a `.tsx` or `.jsx` file.
- A string that holds `code-slop: allow-file` therefore exempts nothing, and the code after it on the line is scanned.
- The advice after the errors of a scan takes its example from the first error that is no `exemption-comment` error, and
  for an `exemption-comment` error it shows the form of a valid exemption comment.
- The commit-msg hook of this repository builds the jar of the current version before each check, so that an older
  jar in `cli/build/libs` cannot check a message with older rules.
- The full runs of PIT in CI leave out the full mutation matrix, because the choice of the classes of a change needs
  only the first test that killed a mutant.
- No Markdown file of the plugin has a code span with a space next to its backticks, which MD038 of markdownlint
  refuses in the build of a consumer, and `ShippedMarkdownTest` fails on such a span.
- The launcher matches the names of the shell tools in any case, without a bracket expression inside a word, which
  codespell read as a misspelling in the copy that `vendor` writes.
- `repeats-production-text` leaves out the text of a check that passes without it, such as `strings.Contains` in an `if`
  of Go that fails the test, `assert.False`, `isFalse()`, and `[[ $output != *x* ]]`.
- `fixed-sleep` takes a timer in the array of `Promise.race` next to another promise as the deadline of a wait for an
  event, as the fix of the rule recommends, and no longer reports it.
- Each command prints its usage on stdout and exits with 0 on `--help`, which `scan-tests` refused as an unknown
  option, and `code-slop --help` prints the usage of all commands.
- `no-first-person-voice` finds the pronoun I only with a verb after it, so a Roman numeral or a type variable passes.
- `no-question-headings` keeps a heading that ends with a question mark, or whose question word an auxiliary verb
  follows in any case, also with not.
- A rule of words gives only candidates for its `candidate-words`, which also have a literal or a technical sense, such
  as `quietly`, `seamless`, `elegant`, `cutting-edge`, `lives in`, and `stands as`.
- `plain-location-wording` fails on `actually lives`, the form of the trope, and gives a candidate for `lives in`.
- `no-inflated-verbs` leaves out the noun `utilization`, and `no-figurative-jargon` leaves out `escape hatch`, which
  this repository keeps in its `[vocabulary.avoid]`.
- A quotation in single or typographic quotes keeps its words in the writing rules, and `no-typographic-characters`
  still finds the typographic quotes. An apostrophe, as in `it's` or `'90s`, opens no quotation.
- The writing rules leave out a passage in another language than English.
- `no-typographic-characters` finds the German quotes and the guillemets as well, and its rationale names the typed
  characters as the convention of plain text.
- A table whose first column holds only short labels, such as words or symbols, quotes the words of that column,
  as a table of vocabulary to avoid does.
- `no-emoji-in-messages` finds an emoji by its Unicode properties, so a symbol of text such as U+2718 passes, and the
  rules of words keep the words of a sentence with a keyword of BCP 14, such as SHOULD.
- `sentence-case-headings` and `no-stock-phrases` state conventions of ai-slop, so they give candidates until
  `[writing] conventions` names them, as `config/code-slop.toml` of this repository does.
- The text of an HTML element of code, such as `<kbd>`, is code for the writing rules, a single quote opens a quotation
  before an ellipsis, and a line in another language leaves the rules also inside an English passage.
- `a classic` of `no-appeal-to-familiarity` and the bare `delve` of `no-inflated-verbs` give candidates, and an emoji
  after an article names the symbol for `no-emoji-in-messages`.
- `docs/measurements.md` measures the writing rules on third-party text and eight public repositories.
- `keep-a-changelog-format` accepts SemVer and CalVer versions, such as `2026-11_rev1`, and `versionPattern` of a
  changelog sets another pattern. The versions follow SemVer, their numbers, or the dates of their headings.
- A changelog heading that `keep-a-changelog-format` cannot read gives one violation, and `keep-a-changelog-format`
  still reads the sections below it.
- A limits file without `lineLength` allows 120 characters per line, as `short-prose-lines` states.
- `decision-record-follows-template` reads the status, the date, the people, and the options only where the template has
  them, also from the front matter of MADR or the `Date:` line of Michael Nygard.
- The templates of MADR and of Michael Nygard no longer stop `decision-record-follows-template`.
- An optional section of the template may be missing from a record, and `fileName` of an `adr` entry sets the pattern of
  the name, by default a number of three or more digits, such as `0001-name.md`.
- The rule index names `code-slop check-markdown --fix` by default, and its default marker line names the command and
  the folder, so a repository with `command = "gradle ruleIndex"` keeps the marker of Coffee Kitty and campus.
- `includeUnscopedRules` counts the rule files of `[markdown.rule-index] folder`, and the advice of
  `file-within-line-limit` names no folder.
- `code-slop glossary` reads the concept tables headed `Preferred term` or `Concept` and the accepted forms of an
  older glossary of ai-slop, and it names each table that it does not read on stderr.
- `[writing] kinds = ["comment"]` alone applies the writing rules to the comments of every language, and only
  `[comments] languages` turns on the comment rules of `check-comments`.
- A license notice is no comment for the comment rules and no prose for the writing rules, so the checks never tell an
  agent to delete a copyright line, an SPDX line, or the text of a license.
- The comment profiles name the directives of the common tools of each language, such as `# pylint:`, `// +build`,
  and `biome-ignore`, and `[comments] directives` adds the patterns of a repository.
- A file that a generator marks, such as with `// Code generated ... DO NOT EDIT.` of Go, stays out of `check-comments`.
- A pointer names a record as `ADR-1`, `ADR 1`, or `ADR-0001` and a document as any Markdown file, and `check-comments`
  finds the folder of the records among `docs/adr`, `doc/adr`, and `docs/decisions`.
- `[comments] external-prefix` sets the text before the link of a pointer to an external constraint.
- `short-doc-comment` applies only with `[comments] max-doc-lines` or `max-package-lines`, because no default limit fits
  the doc comments of third-party code, and `rules` with `short-doc-comment` and without a limit is a failure.
- `code-slop writing` and `check-messages` leave out a source file that a generator marks, as `check-comments` does.
- `numbered: false` of an `adr` entry leaves out `decision-records-numbered-without-gaps` for records named by their
  date, such as `20260101-name.md`.
- The hook runs `check-comments` after an edit also when `[writing] kinds` holds `comment` without
  `[comments] languages`, as `docs/design.md` states, so the writing rules of comments give feedback.
- `runner-skips-test-form` takes the type of an expression body from its last call, also in the lambda of `with`, so
  `assertEquals` gives no finding.
- The new candidate detector `Junit5UnknownReturn` reports a call of an unknown type, such as a helper.
- The detectors of AssertJ take a call for an entry of AssertJ only when the imports resolve its name to AssertJ, so a
  helper such as `assertThatStatusIs` and `MatcherAssert.assertThat` give no finding.
- `repeats-production-text` ends an operand of `==` at the end of its statement, at a line break outside brackets, and
  at `and` of Python, so the literals around an `assert` of Python are no compared text.
- `repeats-production-text` reads the condition of an `assert` of Python as compared text, without the message after its
  comma, and a check of absence such as `not in` under it. `assert` of Python is no call.
- `repeats-production-text` compares the first two arguments of an assertion of the shell that no framework declares, so
  the message of a helper such as `assert_eq` gives no finding.
- bats-assert compares every argument.
- `repeats-production-text` leaves the docstrings of Python out of the texts of the production code, as it leaves out
  the comments of the other languages. A language adapter declares them with `docstrings`.
- The scanner skips the packages of Python that a project vendors or installs, such as `_vendor`, `site-packages`,
  `.venv`, and `.tox`, so a full scan no longer fails on the tests of a vendored package.
- An exemption comment covers the whole statement after it, such as an `if` of Go whose condition starts with a call
  and goes on over several lines, and in Python the indented block of a statement that ends with `:`.
- `tests-copied-production-function` finds the body of a Python function by its indented block, so a change of another
  function of the file no longer changes its hash.
- The scanner reads the tests of Python with the rules of every language, as the README now says, and leaves out the
  tests of Lua, whose assertions of busted no detector reads. A language adapter declares it with `scanned`.
- `sets-unit-configuration` finds an exported timing field of an unexported field of the unit, such as
  `c.httpClient.Timeout`, whatever that field is called, instead of only `c.http.Timeout`.
- `catalog --check` refuses in a general rule the names of the repositories of `[catalog] repositories`, and the
  rationale of `sets-unit-configuration` names no repository.
- The profile of Bats applies to a file with `@test` or a shebang of `bats`, so a test of shunit2 no longer gets the
  rules and the advice of Bats, such as `ignored-check-status` on `[ -f a ] && [ -f b ]`.
- `weak-assertion-of-known-value` finds the status matchers of Spring, such as `is2xxSuccessful()`, with the new
  detector `SpringWeakStatus`, also without AssertJ, and the profile of AssertJ no longer knows them.
- `boundary-from-production-constant` finds a constant by a word of a limit anywhere in its name, such as
  `NAME_LENGTH_MAX`, but not a string, and `prefixes` adds to `MAX_` and `MIN_` instead of replacing them.
- `repeats-production-text` counts the words of every script, and two characters of a script without spaces, such as
  Japanese, as a word, so a text in Cyrillic reaches `min-words`.
- `skip-without-reason` takes a reason of a disabled test in any script.
- `fixed-sleep` of XCTest takes `Task.sleep` in a child task of a task group that takes the first result with `next()`
  and then calls `cancelAll()` for the deadline of a wait, not for a fixed wait.
- `repeats-production-text` reads `expect(screen.queryByText(x)).not.toBeInTheDocument()` of Testing Library as a check
  of absence. The profiles of Jest and Vitest name the queries and the matcher in their new table `[searches]`.
- `change-weakens-test` reads a threshold of a build file by the path of its keys, also in an element of XML such as
  `<minimum>`, a nested key of JSON or JavaScript, and YAML, and `thresholds` of `[diff]` names the keys of nyc.
- `skip-without-reason` finds `@Ignore` of kotlin.test, and `checks-calls-not-outcome` the bounds `atLeast` and `atMost`
  of Mockito and MockK and a count of `.mock.calls.length` of Jest or Vitest.
- `broad-expected-failure` of testify finds any error through `assert.New(t)` and a suite.
- `docs/design.md` lists the frameworks without a profile, such as pytest, Kotest, Mocha, and swift-testing, what the
  scanner does with their tests now, and the forms that the profiles miss.
- `repeats-production-text` leaves the files in a directory whose name starts with a dot, such as a fake server in
  `.cursor`, out of the production code, as it leaves out the fixtures in `test` or `e2e`.
- `repeats-production-text` and `compares-incidental-prose` leave out an asserted text that the same test supplies
  before it outside every check, such as an input or the result of a stub, unless it copies a production text.
- The new table `[doubles]` of the profiles of MockK, Mockito, testify, and the new profile of gomock names the stubs
  and the verifications of their doubles, such as `On`, `EXPECT`, and `verify`, whose texts are no test inputs.
- `[tests.searches]` of `code-slop.toml` names the searches of the helpers of the tests, with `calls`, `present`, and a
  `reason`, and a scan fails without the reason or on a wrong value. A search looks for the texts of all its arguments.
- A full scan prints the searches of `[tests.searches]` with their reason, and `change-weakens-test` reports each search
  that a change adds to the table.
- `repeats-production-text` reads a count of the results of a search compared with 0, such as `len(x) != 0`, `x.size`,
  `x.length`, `isEmpty()`, or `toHaveLength(0)`, as a check of presence or of absence.
