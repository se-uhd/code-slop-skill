# Changelog

Notable changes to code-slop. The project uses CalVer with a revision counter per month (`YYYY-MM_revN`), as described
in the README. Every release is also a Git tag.

## [Unreleased]

### Added

- The writing rules W1 to W46 of `rules/writing.toml` check the prose of a repository by kind of text, after the tropes
  of tropes.fyi, and a repository opts in per kind with `[writing] kinds` (ADR 014).
- `check-messages` checks the messages of the code, and the checks of comments, Markdown files, and commit messages
  apply the writing rules of their kind.
- `gradle syncWritingRules` copies the selected rules of ai-slop-skill at a pinned version into `rules/ai-slop/`, and
  `writingRulesCheck` fails when the copy no longer matches that version.
- `code-slop writing` reports the writing rules with candidates, `code-slop glossary` lists and checks the terms of a
  repository, and `code-slop tropes` fetches the trope catalog of tropes.fyi.
- The skills `/code-slop:review-writing` and `/code-slop:glossary`, and the trope catalog in `review-comments`.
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
- `scan-tests` accepts the exemption comment `code-slop: allow <ID> <reason>`, a baseline that may only fall, and hashes
  of the production functions that a test-side copy follows.
- The test catalog has general rules in `plugins/code-slop/rules/tests.toml`, which name no language or tool, and
  profiles for 16 frameworks with a bad and a good example per detector.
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
- With `[hook] stop-texts`, the Stop hook also blocks while an edited Markdown file or comment has findings.
- With `[session]`, the hooks of the plugin refuse a brief or a report of a subagent once and note the findings of a
  reply at the next prompt. All parts are off by default, and a reply never blocks.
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
- The hook launcher runs the jar through the runner, so the hooks find Java and the jar without mise as well.
- `check-markdown --only rule-index` checks only the lists of the rule files, and `[markdown.rule-index]` takes
  `in-limits` and `stale-message`, so that a repository keeps a separate task with its own message.
- `sentencesInFirstLine` of a changelog counts the sentences of the first line of a bullet, as mattermost-plugins did.
- A2 runs in diff mode in the hooks: The Stop hook and the commit check block a removed assertion, a new skip, a lower
  threshold of a build file, and a raised count or a new entry of the baseline, and so does an edit of the baseline.
- `[tests.bats] bash` names the Bash of the Bats tests, and T11 flags a `[[ ]]` in the middle of a test only before
  Bash 4.1.
- `[tests] heuristics = "report"` only reports the findings of the heuristic rules I1 and I2, in the scan and in the
  hooks, and the default `"baseline"` counts them against the baseline. I2 is a heuristic rule with a baseline.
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
- The skills `/code-slop:statechart` and `/code-slop:domain-model`, the rules M1 to M12 for models of the code in
  `plugins/code-slop/rules/models.toml`, and the guide `docs/models/jvm.md` on connecting a JVM app to its models.
- `check-commit` checks commit messages, `check-markdown` the Markdown limits, the changelog, the ADRs, and the lists
  of the rule files, and `check-comments` the comments of the languages that `code-slop.toml` names.
- An exemption comment exempts only the rules that it names, and `[exemptions] after` keeps it inside a comment of an
  allowed form, such as `// ADR-024 code-slop: allow N5 <reason>`.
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
  `check-markdown` (MD9), `check-comments` (CM13), and `catalog --check` refuse them outside an exemption comment.
- `[comments] rules` limits `check-comments` to some of its rules, such as CM13 where detekt checks the others.
- `gradle check` runs `check-comments` over the comments of this repository with the words of `config/code-slop.toml`.

### Changed

- A finding of CM13 in a doc comment names the line of its text instead of the line of the opening marker.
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
- New detectors: `verify` without a call in Mockito and assertions without a check in WebTestClient. T11 also flags
  `[[ ]]` and `(( ))` in a Bats test, I5 a sleep in a loop that counts, and N5 a JUnit reason of one word.
- The mutation summary says "unknown" for the tests that kill no mutant when the report cannot tell, and the shell
  sampler stops when a test fails without a mutant and identifies the tests by file and name.
- The profiles name only the native tools and settings that flag their bad examples, and the rules cite only sources
  that support them.
- The detectors of `scan-tests` match tokens, import aliases, call chains, and loops instead of regular expressions,
  and catch 79 of the 81 variants of the adversarial review, which `VariantsTest` checks one by one.
- A check that a call did not happen is not an I2 finding, and I1 compares only the values of assertions with the
  production code, without test names, messages, fixtures, and helpers.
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
- T3c of Go finds the body of an `if` past a composite literal in its condition, such as `[]int{1}` in a call or in
  the statement before `;`, so that an `if` that only logs is no longer missed there.
- T6c hashes the body of a followed function past the brackets of its parameters, so that a default lambda such as
  `rule: (Int) -> Int = { it }` no longer stands for the body.
- T2b of Kotlin ends a declaration without a body also at a line that starts with a modifier, `companion`, `init`,
  or `typealias`, so that a constant of a companion object after a nested data class keeps its class.
- N3 of `node:test` finds the `await` of `assert.rejects` over several lines, such as in `await Promise.all([...])`,
  and only in the statement of the assertion, as the other N3 detectors of TypeScript do.
- T1b of Go knows a variable of a `var (...)` block also after a call on an earlier line of the block, which hid the
  block before.
- A self-comparison of T3 with grouping parentheses, such as `(x + 1) * 2` on both sides, is trivial, and a pattern
  detector finds code after an import on the same line, such as `import ...; test.only(...)`.
- N3 of TypeScript takes time linear in the length of a test: The tokens hold the innermost open bracket of each token
  from one pass, so a Playwright test of 50,000 lines no longer walks back over every statement for each `await`.
- The TypeScript detectors resolve a test or an assertion through a namespace import, such as `vt.it.only`, a member
  in brackets, such as `test["only"]`, an optional call, such as `page.waitForTimeout?.(1000)`, and a call whose
  parenthesis starts the next line. N5 finds a skip of the context of a test without a reason, such as `ctx.skip()`
  of Vitest, `testInfo.skip()` of Playwright, and `t.skip()` of `node:test`.
- N3 of TypeScript finds an assertion in the callback of a `map` whose array nobody uses, an unawaited `test.step` of
  Playwright, and an async function that runs at once and that nobody awaits. N9 finds `.rejects.toBeInstanceOf(Error)`
  and a regular expression of `.*` in `toThrow`, T3 a comparison of constants, such as `expect(1 + 1).toBe(2)`, and
  `toMatchObject` with the value itself, and F6 a `retry` of Vitest in one branch and a count from a `const` of the file.
- The detectors of `node:assert` find an assertion imported by name, such as `strictEqual`, through a namespace import,
  and through `assert.strict`. N9 finds `assert.throws(fn, Error)`, and N6 and N5 know `suite`.
- A rule gives one finding per line where the detectors of two profiles of a file find it, such as Vitest and
  `node:test` in a repository that declares Vitest, and each finding of one detector, such as two texts of I1.
- I5 of Node tells a timer that ends the wait of the test from one that acts on the code under test: A `setTimeout`
  whose callback only resolves the wait, such as the `resolve` of a promise or `done`, stays an error, and one whose
  callback acts on the code under test, such as a change that the code waits for, is a candidate of the new detector
  `NodeTimer` for the review. I5 also finds `promisify(setTimeout)` and `scheduler.wait` of `timers/promises`.
- N1 of JUnit finds a private test, a test of an inner class without `@Nested`, and a test in an annotation group such
  as `@[Test]`. N5 finds an assumption with a constant that always skips, `Assumptions.abort()`, and a
  `TestAbortedException` without a reason, and N8 a catch of `AssertionFailedError` from any import and, in the new
  detector `JvmRunCatchingAssertion`, `runCatching` around an assertion whose result nobody reads.
- N9 of Kotlin finds `assertThatException()`, `isInstanceOfAny` with a broad type, a `catchThrowable` that the test
  only checks for null, and `assertTrue(runCatching { }.isFailure)`. T3 finds a self-comparison after another check of
  AssertJ, a constant, such as `assertThat(1 + 1).isEqualTo(2)`, named arguments, a literal in `assertNotNull`, and the
  BDD `then` of AssertJ. N4 finds `also` without a check, `then` without a check, and `Mockito.verify` without its call,
  and it no longer reports an assertion that goes on to `with`, `run`, `apply`, or a variable that the test uses again.
- I5 of Kotlin finds `LockSupport.parkNanos`, a wait on a latch that nobody else can count down, a reference
  `Thread::sleep`, the poll delay of Awaitility, and a delay in `withContext`, `launch`, or `async` on a dispatcher of
  threads or in a named block of `runBlocking`. I3 finds `FieldUtils` and the suppression of `INVISIBLE_MEMBER`, I6 a
  source path below `..`, after `user.dir`, or after a variable that holds the working directory, and T2b
  `Owner::NAME`, `it` of `let` and `also`, a qualified `with`, an extension of the owner, and a context receiver.
- A full scan reads the production phrases of I1 and I1b and the constants of T2b into one index per scan, and compares
  an asserted text only with the phrases that share its rarest run of letters and digits. T2b looks up the constants
  by their name, so the time of a full scan grows linearly with the size of the repository.
- The scanner skips a test file that marks itself as generated, with `Code generated ... DO NOT EDIT.` before its code
  or `@generated` in a comment of its first ten lines.
- I5 and T3c of Go exempt a file only when plain `go test` builds it on no platform: They evaluate the `//go:build`
  constraint, or the `// +build` lines, before the package clause, so `//go:build !integration` and a line of a raw
  string no longer exempt a unit test. The key `[tests.rules.<ID>] go-build-tags` is gone.
- I5 finds a sleep in a loop that runs once in every language: a `do` or `repeat` loop with the condition `false`, and
  a body that ends each pass with a `break` or `return` that no condition guards, such as `for { time.Sleep(d); break }`
  in Go or `while true; do sleep 1; break; done` in Bats.
- The testify detectors of Go find an assertion of the object of `assert.New(t)` or `require.New(t)` and of a suite,
  also through `Require()` or `Assert()`, and T3 compares its first two arguments there. T3 also finds `Nil` of `nil`,
  `NotNil` of a literal, and a value compared with itself in `ElementsMatch`, `GreaterOrEqual`, `LessOrEqual`,
  `Subset`, and `InDelta`.
- I5 of Go finds a receive from the channel of `time.NewTimer` or `time.NewTicker` and from `time.Tick`, a `select`
  whose one case receives from `time.After`, `Sleep` after a dot import of `time`, and `time.Sleep` as a function
  value.
- T3 of Go finds a condition that never holds after an init statement, such as `if v := f(); v != v`, and the
  negation of `reflect.DeepEqual`, `errors.Is`, or another comparing function of a value with itself.
- T3c of Go finds an error check that logs and returns, such as `if err != nil { t.Log(err); return }`, and counts a
  print to `os.Stderr` or `os.Stdout` as a log, and it leaves out `TestMain`, which has no test to fail.
- T1b of Go matches a field whose name ends with timeout, wait, delay, or interval in any case, such as `c.timeout`
  or `c.retryDelay`, with a unit such as `Ms` after it.
- T3 of XCTest finds `XCTAssertNil(nil)`, `XCTAssertNotNil` of a literal, and a value compared with itself in
  `XCTAssertGreaterThanOrEqual` and `XCTAssertLessThanOrEqual`, and N5 finds `XCTSkipIf` and `XCTSkipUnless` under a
  comparison of literals or of a value with itself, such as `XCTSkipIf(1 == 1)`.
- I5 of XCTest finds `asyncAfter` whose block only fulfills an expectation that the test waits for, which is a fixed
  wait. A block that acts on the code under test after the delay, such as one that frees a lock, is a candidate of I5
  for the review, and `RunLoop.current.run(mode:before:)` stays no finding, because it returns at its first event.
- I5 of Bats finds `sleep` by its path, such as `/bin/sleep 1`, through `command`, `builtin`, `exec`, `nohup`, or
  `env`, in a subshell, and in a command substitution, such as `: "$(sleep 1)"`. A sleep in the background, such as
  `( sleep 0.5; flock --unlock 9 ) &`, acts on the code under test after a delay, so it is a candidate of I5 for the
  review instead of an error.
- T3 of Bats finds a check that compares a value with itself, such as `[ "$output" = "$output" ]` or
  `assert_equal "$status" "$status"`, a run in a test on one line, such as `@test "x" { run tool; }`, and reads a
  check after a run on the same line. An indented test ends at its own closing brace.
- T3 of Bats reads each test in one pass instead of copying the rest of the test for each `run`, so its time grows
  linearly with the length of a test.
- N2 and T3c of Go take time linear in the length of a file: N2 counts the uses of the names once per file, and T3c
  groups the calls by their test function in one pass. A Go file of 100,000 lines scans in 2.6 s instead of 21 s.
- T1b of Go skips a field of a value that the test builds as a composite literal or a zero value and passes to a
  call, such as `cfg.readTimeout = time.Second` before `newServer(cfg)`, which injects the configuration through the
  interface of the code.
- An exemption comment on a line of its own ends its statement at the bracket that pairs with the first bracket of the
  statement, or at its own line, so a string with a parenthesis, such as `Regex("""d="([^"]+)"""")`, no longer stretches
  it to the end of the file. In the scanner, a comment above a class or a `describe` block covers only its head, and an
  exemption of a rule that the scan checks in the file but that covers no finding is an `ALLOW` error.
- I1 and I1b find the strings of the assertions of a file by a binary search in the merged ranges of the assertions,
  so their time grows linearly with the length of a test.
- Each entry of `[tests] exclude` takes the form `{ path = "<glob>", reason = "<reason>" }` with a reason of at least
  two words, as `[writing] exclude` does. A plain glob excludes nothing and fails the scan, and a full scan names each
  excluded path with its reason. `prefixes` of T2b that drop `MAX_` or `MIN_` and a `min-words` above its default need
  the `reason` of their rule table, as `enabled = false` and `exclude` do.
- `--check-baseline-against` and the baseline guard of the hooks fail when the configuration checks less than at the
  base revision: a rule turned off, a new glob of `exclude`, a glob dropped from `[tests] include`, a prefix dropped
  from `prefixes` of T2b, a raised `min-words`, `heuristics = "report"`, `[exemptions] after` removed or given a pattern
  that also accepts the plain form, a newer Bash in `[tests.bats] bash`, or `[hook] tests` or `stop` turned off.
- A repository with more than one configuration file, such as `code-slop.toml` next to
  `.claude/code-slop/code-slop.toml`, is an error of every command instead of a replacement of the other file, and the
  baseline guard of the hooks reports it as an A2 violation.
- `scan-tests` reads a test file with a byte that is no UTF-8, such as one in ISO-8859-1, with the replacement
  character instead of failing, and so does the A2 check of the hooks. It skips a test file that is a symbolic link
  with a note, and a full scan skips a test file that the working tree no longer has. The hooks block on a test file
  that the scan cannot read instead of only telling the user.
- `scan-tests` resolves the directory of a path argument by its real path, so that an absolute path through a symbolic
  link to the root, such as `/tmp` on macOS, gets the counts of the baseline of the file.
- T6c compares the whole hash of `code-slop: follows`, which needs the 12 hexadecimal digits that `--update-follows`
  writes, so that a prefix such as `sha256:e` no longer passes, and it reports a path that leads out of the
  repository instead of hashing a file there.
- A line of the baseline that is no entry, such as one with spaces instead of tabs, is a failure of `scan-tests` and
  of `--check-baseline-against` that names the line, and `--update-baseline` leaves such a baseline as it is.
- The lexers close a raw string of Kotlin at the last three quotes of a run, such as `"""a """"`, read the raw strings of
  Swift with any number of `#`, such as `##"a "# b"##`, with their escapes and interpolations, and read the elements
  of JSX in a `.tsx` or `.jsx` file, with the text, the closing tags, the strings of the attributes, and the expressions
  in braces. A string that holds `code-slop: allow-file` therefore exempts nothing, and the code after it is scanned.
- The advice after the errors of a scan takes its example of an exemption comment from the first error that is no
  `ALLOW` error, and for an `ALLOW` error it shows the form of a valid exemption comment.
