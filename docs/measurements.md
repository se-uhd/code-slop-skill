# Measurements of the test scanner, the writing rules, the text hooks, and PIT

On 2026-11-27, `code-slop scan-tests --candidates` ran read-only over clones of the main checkouts of the five
repositories that use code-slop, with the defaults and without a configuration file. The clone of mattermost-plugins
leaves out `coffeekitty/server/knowledge/` and `coffeekitty/spec/`, and the clone of pi-mail leaves out `local/`. The
table under Errors counts the errors per rule and repository after the tuning that is described in the later sections. A
false positive is a finding without the pattern of the rule. A justified finding has the pattern on purpose, and the
repository allows it with an exemption, a configuration, or the baseline. The time is the median of three runs of the
jar on one machine (16 cores, Apple M4 Max) while other builds ran.

| Repository | Commit | Test files | Time |
| --- | --- | --- | --- |
| coffee-kitty | b8fb740 | Kotlin | 1.2 s |
| campus-coffee-consumption | 80944ccf | Kotlin, TypeScript | 2.9 s |
| mattermost-plugins | dd58a65 | Go, TypeScript | 1.5 s |
| pi-mail | dd986d0 | TypeScript, shell | 1.0 s |
| seuhd-infra | v7.1.1 (35007b5) | bats | 0.5 s |

## Errors

| Rule | coffee-kitty | campus | mattermost | pi-mail | seuhd-infra | False positives | Justified |
| --- | --- | --- | --- | --- | --- | --- | --- |
| `boundary-from-production-constant` | 14 | 37 | | | | 0 | 26 in `models/`, where the model abstracts the numbers by design |
| `sets-unit-configuration` | | | 6 | | | 0 | 0; the timeouts of the unit under test, which the rule defines as findings |
| `reaches-into-internals` | 6 | 7 | | | | 0 | all 13 in `models/`, which checks the code by reflection by design |
| `searches-console-for-log-level` | 4 | | | | | 0 | 0; 4 lines in 2 tests |
| `fixed-sleep` | | 1 | 6 | 8 | 1 | 0 | delays of a fake server or a route on purpose, and a lock released from a background job |
| `searches-source-text` | 5 | 8 | | | | 0 | all 13 in `models/`, where the rule checks read the models and the source on purpose |
| `broad-expected-failure` | | 1 | | 3 | | 0 | 0 |
| `retry-hides-flaky-test` | | 1 | | | | 0 | 0; `retries: process.env.CI ? 1 : 0` of `frontend/playwright.config.ts` |
| `ignored-check-status` | | | | | 1 | 0 | 0; a check before `&&` in the middle of a test. The 46 `[[ ]]` in the middle of a test count only with `[tests.bats] bash` before 4.1, and seuhd-infra runs Bash 5 on Ubuntu 26.04 |
| `checks-calls-not-outcome` (baseline) | 1 | 54 | | | | not classified | the call orders in campus that ADR 020 of campus requires |
| `repeats-production-text` (baseline) | 6 | 189 | 392 | 481 | 23 | not classified | see below |

`repeats-production-text` and `checks-calls-not-outcome` are heuristic and run against a baseline: A repository records
the current count per file once, and a new occurrence fails. `checks-calls-not-outcome` in campus has 43 findings in
Kotlin and 11 in TypeScript. A check that a call did not happen, such as `never()`, `times(0)`, or
`verifyNoInteractions`, and a count of one, which the plain `verify` already expresses, are not
`checks-calls-not-outcome` findings. In coffee-kitty, the four `repeats-production-text` findings of the first
measurement are the incidental messages of finding I-1 of its review. The two new ones are expected messages in an
assertion that spans several lines. The reviews counted 94 such assertions with at least two words in
mattermost-plugins and 201 test lines with at least five words in pi-mail, against 406 and 470 here with at least three
words on both sides. In mattermost-plugins, most findings are `if !strings.Contains(got, "...")`, which the first
version took for a check of absence. In pi-mail, 7 of the findings come from the lexer of `fix-checkers`, which splits a
template string of the production code at its interpolations.

The counts of `repeats-production-text` and `compares-incidental-prose` come from a scan of the same commits on
2026-11-30. By then, both rules left out an asserted text that the same test supplies earlier, outside every check,
unless the text copies a production text. Compared with the scan of 47b1ea81 (6, 194, 392, 485, and 23 findings, and 7,
30, 91, 176, and 56 candidates), this change removes 4 findings in pi-mail and 11 candidates. Each of them is a test
input, such as the answer of a fake calendar or the note of a correction. Since the same day, `repeats-production-text`
also treats a comparison of the result count of a search with 0 as a check of presence or absence. It therefore leaves
out 5 more findings in campus, where end-to-end tests check with `toHaveCount(0)` that an error text is gone.

The other deterministic rules `runner-skips-test-form`, `undiscovered-test`, `assertion-not-awaited`,
`assertion-without-check`, `skip-without-reason`, `focused-test`, `swallowed-failure`, `always-passing-test`,
`logs-instead-of-failing`, and `compares-error-by-text` did not give a finding in the five repositories.

## Candidates

Candidates need judgment, so the scan prints them only with `--candidates`, for the review skills.

| Rule | coffee-kitty | campus | mattermost | pi-mail | seuhd-infra |
| --- | --- | --- | --- | --- | --- |
| `compares-incidental-prose` | 6 | 26 | 87 | 174 | 56 |
| `uncontrolled-clock-or-locale` | | 17 | 178 | 9 | 11 |
| `weak-assertion-of-known-value` | 14 | 47 | | | |
| `swallowed-failure` | 1 | 14 | | | |
| `double-discards-needed-data` | | | 4 | | |
| `double-reads-arguments-by-position` | | | | 9 | 2 |

## Tuning

The first run found these false positives, and the rules changed so that none remains:

- `runner-skips-test-form`, 10 in campus: A test name in backticks with an apostrophe, such as `user's`, opened a
  character literal, so the detector took the next function for the test. The Kotlin adapter now reads a name in
  backticks as an identifier.
- `fixed-sleep`, 13 in campus and pi-mail: `setTimeout` without a delay or with a delay of 0 yields one turn of the
  event loop and waits for nothing, and a sleep in a loop polls. `fixed-sleep` now skips both, in every language.
- `broad-expected-failure`, 1 in campus: `.not.toThrow()` asserts that nothing throws, so its missing argument is
  correct.
- `sets-unit-configuration`, 5 in mattermost-plugins: an exported field of a configuration that the test passes in, and
  a variable that the test file declares itself. `sets-unit-configuration` now flags unexported fields, package
  variables of the production code, and the timeout of an HTTP client.
- `logs-instead-of-failing`, 6 in mattermost-plugins: Probes under the build tag `probe` log by design.
  `logs-instead-of-failing` and `fixed-sleep` skip a file that plain `go test` does not build on any platform because
  of the build constraint before its package clause, such as `//go:build probe`.
- `ignored-check-status`, 1 in seuhd-infra: `&&` inside `[[ ]]` is an operator of the condition, not a command list.
- `boundary-from-production-constant`, 1 in coffee-kitty: `Int.MAX_VALUE` of the standard library.
  `boundary-from-production-constant` now needs the class or object that declares the constant in the production code,
  or an import of the constant.
- `searches-console-for-log-level` counted the imports of a test as well, so a pattern detector now skips import
  statements.
- `searches-source-text` flagged a test that writes a file under `src/main/`, so it now needs a read of the path.

## Tuning after the adversarial review

An adversarial review found 81 syntactic variants that 20 of the 21 deterministic rules did not detect, such as an
import alias of `@Test`, `it.only.each`, `void expect(...)`, a sleep in the loop over the cases of a table-driven test,
and a matcher on the next line. The detectors now match lexer tokens, import aliases, call chains, and loops, and a scan
finds the loops once per file. `VariantsTest` checks each variant. A new measurement on 2026-11-27, after
`fix-checkers` and `fix-hooks` were merged, found that the scanner catches 79 of the 81. The lexer reads a bash
here-string, and a full scan reads a test file with a name that Git quotes (M2), such as `ÜberweisungTest.kt`,
`With SpaceTest.kt`, and names with a quote or a backslash. The scanner misses the exported field and the composite
literal of `sets-unit-configuration` (G07, 2), which set the configuration that a caller passes in. The first tuning
excluded them after 5 false positives in mattermost-plugins.

The same review changed the measurement in these ways:

- The scanner skips only the generated directories that a language adapter declares relative to the root, so the tests
  of a package named `build` or `vendor` count. Outside a Git working tree, the scanner walks the files on disk.
- `assertion-without-check` accepted only a check in parentheses. `assertThat(x).isNotNull` and `.singleElement()` are
  checks too, which removes 14 false positives that the first version of the token detectors gave in campus.
- `fixed-sleep` skips a polling loop without braces, such as `for (let i = 0; i < 150 && !done(); i++) await sleep(10)`,
  which gave 4 false positives in pi-mail and 1 in mattermost-plugins, where the sleep is the post statement of the
  loop.
- `repeats-production-text` reads the values of assertions and the operands of `==` and `!=`, also over line breaks, and
  no longer the name of a test or the message of an assertion. A fixture or a helper under `test`, `e2e`, or `testdata`
  is not production code.
- `checks-calls-not-outcome` is heuristic, and checks that a call did not happen are not findings, as the students asked
  in their review of coffee-kitty.
- For Mockito, `assertion-without-check` took `totpService.verify(...)` in a stub for a verification without its call,
  which gave 8 false positives in campus. It now reads the call chain and needs the `verify` of Mockito.
- The scan of campus takes half the time, because a scan finds the loops of a file once.

## Time units that mark a limit

The Bats form of `boundary-from-production-constant` came from the review of the seuhd-infra tests on 2026-12-03.
`tests/mac-agent.bats` sources `mac/agent.sh` and computes its times from `CACHE_SECONDS`, `RETRY_SECONDS`,
`BREW_SECONDS`, and `MAS_SECONDS`, so a changed constant passed all 55 tests. None of these names contains `MAX`, `MIN`,
or `LIMIT`. A plural time unit at the end of a name with two or more parts therefore now marks a limit in every
language, such as `CACHE_SECONDS`, `SHOW_DELAY_MS`, or `timeoutMillis`. A singular unit stands for an instant or a
factor, such as `TOTP_FIXED_EPOCH_SECOND` or `MILLIS_PER_SECOND`, and a unit alone, such as `DAYS`, does not name a
quantity. The scans with `main` (0fbbea07) and with the change gave these errors of the rule:

| Repository | Before | After | New findings |
| --- | --- | --- | --- |
| seuhd-infra 4cbe332 | 0 | 12 | 11 in `tests/mac-agent.bats`, and `PLUGIN_MANIFEST_MAX_BYTES` in `tests/mattermost.bats` |
| pi-mattermost 0c55796 | 7 | 20 | `WATCH_FOR_MS` and `WATCH_EVERY_MS` in `test/launcher/launcher.test.ts` (13) |
| campus-coffee-consumption 81822893 | 7 | 16 | `SHOW_DELAY_MS` of the loading bar (9) |
| pi-mail a5f0f13 | 1 | 2 | `PENDING_MS` of the mailbox journal (1) |
| coffee-kitty 8fc0cdb | 0 | 0 | |
| mattermost-plugins b39fe2b | 0 | 0 | |

Each new finding is a test that passes with a wrong value of its constant, such as a `WATCH_FOR_MS` of 6 s in a test
with the message "watched for 60 s". The first version of the change also reported three reads that do not give a
boundary value, which the boundary value rules in [design.md](design.md#test-scanner) now leave out. Two of them are the
ticks of `BATCH_MS` in `test/extension/runtime.test.ts` of pi-mattermost, which end a batch in a test of secret masking
that does not check a time. The third is `say timed_out "$RECEIVER" "$SEND_SECONDS"` at line 459 of
`tests/mac-agent.bats`, which builds the expected message. The 15 findings that the rule gave before the change stay.
Time constants that the tests of the Kotlin consumers declare themselves, such as `TIMEOUT_SECONDS`, do not give a
finding.

## Data files that the production code reads

The review of the seuhd-infra tests on 2026-12-03 found that `tests/mac-agent.bats` and `tests/mac-check.bats` read
`mac/products.tsv`, the table of programs whose versions the agent checks, and that the scanner did not read this
table. The scanner now reads the values of such a data file as production text for `repeats-production-text`
([design.md](design.md#test-scanner)). The scans of `main` (2541a958) and of the change ran over clones of the six
consumers without their baselines. `main` and `mac-commands` of seuhd-infra were the same commit.

| Repository | Data files and the production files that name them | Errors | Candidates |
| --- | --- | --- | --- |
| seuhd-infra 1181d5c | `mac/products.tsv` (`mac/agent.sh`, `bin/mac-check`) | 22 | 43 |
| pi-mattermost 6762f95 | `protocol/schema.json` (`src/protocol/validate.ts`), `package.json` (`tools/check_refs.py`) | 13 | 17 |
| pi-mail 91dfacc | `scripts/repo/markdown-limits.json` (`scripts/repo/check-markdown.mjs`), `local/config.example.json` (`scripts/install.mjs`) | 374 | 119 |
| campus-coffee-consumption 02fd3d99 | `frontend/src-gen/api-docs.json`, `frontend/package.json`, and 9 files of the tools of the frontend (`application/build.gradle.kts`), `config/repository-advisories-allowlist.json` (`scripts/check-repository-advisories.py`) | 194 | 83 |
| mattermost-plugins 50fc5a6 | `internal/lectureperiods/lecture-periods.json` (messages of `calendar/server/terms.go`), `pi/server/protocol/schema.json` (`schema.go`) | 182 | 229 |
| coffee-kitty d7849d0 | none | 4 | 15 |

In each repository, each rule gave the same findings before and after the change: No test of the six consumers
compares a data file value of at least three words that no string literal of the production code also spells out.
With `[tests] data = ["*/plugin.json"]`, which the build scripts of mattermost-plugins read as `"$plugin/plugin.json"`,
the scan of mattermost-plugins did not change either.

A value needs the `min-words` of the rule, as a string literal does. A trial that reported every compared text equal to
a value of the data files, whatever its word count, found 394 test lines: 1 in seuhd-infra, 235 in pi-mattermost, 40 in
pi-mail, 73 in campus, and 45 in mattermost-plugins. Three of them repeat a value of a table: `--version` of
`mac/products.tsv` at `tests/mac-agent.bats:628`, and the last day `2030-07-27` and the label `2026/27` of
`lecture-periods.json` in `internal/lectureperiods/lectureperiods_test.go`. The others are the protocol types and
fields of pi-mattermost, which its schema defines as a contract, the JSON keys of the campus API, and the invented
examples of `local/config.example.json`, which the pi-mail tests use as well. The seuhd-infra stub that answers only
`--version` (`tests/mac-agent.bats:446`) holds the option as an unquoted word, which is not a string literal.

Whether a row of a data file lacks a test needs judgment as well. A trial rule counted a row as tested when a test file,
or a file in a test directory, held a value of the row that no other row of the file has, at word boundaries. A row was
a line of a table or an object in a JSON array. The trial reported 332 rows without a test in 8 of the 19 data files:
65 in each copy of `schema.json` (the protocol definitions), 109 in `package-lock.json`, 80 in `api-docs.json` (the
tags and parameters that the build generates), 8 in `markdown-limits.json` and 1 in the advisory allowlist (entries
that a build check applies to the repository), and 4 in the configuration of Stylelint and Angular. None of them is a
table row that a test should cover. The only row of `mac/products.tsv` that counted as tested did so because many tests
name `postgres`, also tests that do not read the table. The rule `data-row-without-test` therefore has the class
judgment, and in step 4 of `review-tests`, the reviewer judges each data file row that `scan-tests --list-data` prints.

## Shell tests that run jq modules

The review of the seuhd-infra tests on 2026-12-03 found that the scanner did not read the jq modules
`lib/mac-report.jq` and `lib/mac-versions.jq`, which only the Bats tests run. The change reads their strings as
production text for shell tests and finds `jq -e` with a filter that compares a value with itself. It reports an
expected value that calls a function of a module as a candidate of `expected-from-code-under-test`
([design.md](design.md#test-scanner)). `scan-tests --candidates` with `main` (2541a958) and with the change, without the
baselines, gave the same findings by rule in each repository:

| Repository | Errors | Candidates |
| --- | --- | --- |
| seuhd-infra `main` 43c4eca | 14 `boundary-from-production-constant`, 8 `repeats-production-text` | 11 `compares-incidental-prose`, 7 `double-reads-arguments-by-position`, 1 `fixed-sleep`, 1 `proof-by-absent-log-line`, 24 `uncontrolled-clock-or-locale` |
| seuhd-infra `mac-commands` 1181d5c | the same | 10 `compares-incidental-prose`, the others the same |
| pi-mattermost 6762f95 | 13 `boundary-from-production-constant` | 1 `double-discards-needed-data`, 9 `double-reads-arguments-by-position`, 1 `fixed-sleep`, 6 `uncontrolled-clock-or-locale` |
| pi-mail 91dfacc | 1 `boundary-from-production-constant`, 2 `fixed-sleep`, 371 `repeats-production-text` | 92 `compares-incidental-prose`, 12 `double-reads-arguments-by-position`, 5 `fixed-sleep`, 10 `uncontrolled-clock-or-locale` |
| campus-coffee-consumption 02fd3d99 | 194 `repeats-production-text` | 10 `compares-incidental-prose`, 13 `swallowed-failure`, 19 `uncontrolled-clock-or-locale`, 41 `weak-assertion-of-known-value` |
| mattermost-plugins 20a0eab | 5 `fixed-sleep`, 172 `repeats-production-text`, 5 `sets-unit-configuration` | 114 `compares-incidental-prose`, 5 `double-discards-needed-data`, 110 `uncontrolled-clock-or-locale` |
| coffee-kitty d7849d0 | 4 `searches-console-for-log-level` | 2 `compares-incidental-prose`, 13 `weak-assertion-of-known-value` |

Only seuhd-infra has jq modules. Its tests do not compare a text that only a module spells out and do not use `jq -e`.
They run a module only for the actual value of a check, in the five calls of `tests/mac-agent.bats`. A copy of
seuhd-infra at 1181d5c with the probes of the review gave the three findings that the reviewers expected. A sentence of
`lib/mac-report.jq` in a check is a `repeats-production-text` finding instead of a `compares-incidental-prose`
candidate. `jq -e -n '"x" as $x | $x == $x'` is an `always-passing-test` finding. A check with an expected value that
runs `report` or `command` of the module, as lines 1189 and 1407 of `tests/mac-agent.bats` do with their sides swapped,
is a candidate of `expected-from-code-under-test`.

## Mocked timers of node:test

Resetting the timer mock of `node:test` leaves each pending timer at its old place in the queue
([design.md](design.md#test-scanner)), as pi-mattermost found on 2026-12-03 (row 805 of its `REVIEW.md`).
`scan-tests --candidates` with `main` (120ed781) and with the change, with the configuration and the baseline of each
repository, gave these errors of `order-dependent-tests`, and the other findings stayed the same:

| Repository | `main` | Change |
| --- | --- | --- |
| pi-mattermost bed5d95 | 0 | 6, in `test/extension/prompts.test.ts` |
| pi-mail f7cb248 | 0 | 0 |
| campus-coffee-consumption 82908810 | 0 | 0 |
| mattermost-plugins 5f6ff05 | 0 | 0 |

Only pi-mattermost mocks the timers of `node:test`. campus-coffee-consumption uses the fake timers of Vitest, and the
tests of pi-mail and mattermost-plugins do not mock timers. The six findings have the pattern of the rule and are
justified: Each of six tests in `prompts.test.ts` enables the module-wide mock and resets it in its `finally`. Before
the reset, each test stops its prompts, which clears their timers, following the first fix of the rule. A probe that
wraps the mocked `clearTimeout` and `clearInterval` found that none of the 22 tests of the file clears a timer of an
earlier mock. A test that fails before the stop leaves its timers pending, and no later code clears them, so no test of
the file loses a timer now. An exemption comment that names `prompts.stop()` allows the file. The probe did find such a
clear when the test of `download.test.ts` and the stall test ran in one process: The HTTP client of `fetch` cleared a
timer of the download when its socket closed during the stall test. At c98c2b3 of pi-mattermost, the scanner reports
the three tests of `test/launcher/waits.test.ts` that row 805 describes. After f3a9556, which shares one mock, it
reports none. On 2026-12-05, a version that counts the mocks of a file instead of its tests, follows the import names of
`node:test`, and counts a call in a loop as two runs gave the same errors in the four repositories, because none of them
enables a mock in a group hook, under an alias, or in a loop.

## Test levels

On 2026-12-07, the rules of `tests-at-wrong-level` ([design.md](design.md#test-levels)) ran on two commits of
each repository: the parent of the commit that moved the system test checks to the API (coffee-kitty 31c4185 and
campus-coffee-consumption 3db80335), and `main` (coffee-kitty 6668409 and campus-coffee-consumption c3674af4). The
counts are errors:

| Rule | coffee-kitty 31c4185 | coffee-kitty 6668409 | campus 3db80335 | campus c3674af4 |
| --- | --- | --- | --- | --- |
| `system-test-checks-back-door` | 13 | 0 | 90 | 9 |
| `system-test-calls-back-door` | 0 | 0 | 2 | 0 |
| `unit-test-starts-infrastructure` | 0 | 0 | 2 | 2 |
| `integration-test-mocks-subject` | 0 | 0 | 0 | 0 |
| `controller-test-mocks-services` | 0 | 0 | 0 | 0 |

In coffee-kitty, the 13 errors are the 13 checks that 70cc9f8 moved to the API, each of which read the result through a
domain service. In campus-coffee-consumption, the errors include the six checks of the three tests that fb8db1c2 moved
to the API, and 84 checks of tests that later commits moved to the API or labeled gray-box. Two checks in a block that
calls a service do not give an error. An argument of the call comes from a helper in a file that sends requests, so the
value comes from both a component and a request, which the rule leaves to judgment. On `main`, the two errors of
`unit-test-starts-infrastructure` are two migration tests that start a database container and have no marker of
another level in their names or their KDoc. Neither repository has a controller test with MockMvc and a mock, also with
the convention named, or a mock in an integration test.

A gray-box test must declare itself with the word `gray-box` and a reason before or after it. On `main` of
campus-coffee-consumption, the nine errors of `system-test-checks-back-door` are the checks of three classes. The test
rules of the repository list these classes as gray-box tests of the database, but their KDoc gives a reason without
the word `gray-box`, so the repository should fix the KDoc. When a KDoc that names the back door, such as a table or a
component type, counted as the declaration, these nine checks passed, and so did 22 checks at 3db80335. A later commit
moved 18 of these 22 checks, those of the event log, to the API, so such a KDoc hides true findings. A test seed, a
database cleaner, and a second connection that only waits for a lock did not give a finding.

## Recommended configuration for the consumers

The justified findings in `models/` of coffee-kitty and campus follow from a design decision of each repository, so
each repository should configure them once:

```toml
[tests.rules.boundary-from-production-constant]
exclude = ["models/**"]
reason = "The model abstracts the numbers of the domain by design."

[tests.rules.reaches-into-internals]
exclude = ["models/**"]
reason = "The conformance tests read the model classes by reflection by design."

[tests.rules.searches-source-text]
exclude = ["models/**"]
reason = "The rule checks of the models read the models and the source on purpose."
```

A rule that the configuration turns off or narrows needs such a `reason`, and a full scan prints it.

Each campus test file with a call order that ADR 020 of campus requires should take
`code-slop: allow-file checks-calls-not-outcome ADR-020 requires the lock order`.

## Writing rules

On 2026-11-27, `code-slop writing --candidates --range HEAD --max-count 200` ran read-only over the main checkouts of
the five repositories and of this repository, with the defaults and without `[writing]`. Every kind of text therefore
counted: the comments and messages in every language, the Markdown files, and the last 200 commits without merges (121
in coffee-kitty, 150 in pi-mail, and 105 in seuhd-infra). mattermost-plugins left out `coffeekitty/server/knowledge/`
and `coffeekitty/spec/`, and pi-mail left out `local/`, through `[writing] exclude`. The commits were coffee-kitty
b8fb740, campus-coffee-consumption 80944ccf, mattermost-plugins dd58a65, pi-mail dafe4b7, and seuhd-infra 9387f27. A
false positive is a finding on text that the rule does not target, such as a key symbol for `no-typographic-characters`.
A finding in a copy of another text counts as a copy, and a repository should exclude such copies with
`[writing] exclude`. The deterministic rules without a row in the table have no finding in any repository.

The adversarial review of 2026-11-28 found false positives that the sample of that run missed, and the branch
`fix-writing-review` removed them. `code-slop writing --range HEAD --max-count 200` of that branch then ran read-only
over the main checkouts again (coffee-kitty b8fb740, campus-coffee-consumption 80944ccf, mattermost-plugins dd58a65,
pi-mail c0ff870, and seuhd-infra 6c378d3), with the same exclusions and `**/.env*`. Every hit of a deterministic rule
was judged, except for `sentence-within-word-limit` in campus and mattermost-plugins, which have more than 40 hits each.
For these two, a random sample of 40 per repository (seed 2026) was judged. The sample covers every file type among
their hits (`.kt`, `.ts`, `.js`, and `.sh` in campus, `.go` and `.sh` in mattermost-plugins), so no file type was left
unjudged. The table holds the counts of that run, except that the column of this repository keeps the counts of the
first run. The files of this repository on the branch have no finding.

| Rule | coffee-kitty | campus | mattermost | pi-mail | seuhd-infra | code-slop | False positives |
| --- | --- | --- | --- | --- | --- | --- | --- |
| `sentence-within-word-limit` sentence of more than 35 words | 11 | 284 | 217 | 34 | 15 | 0 (59 rewritten) | 0 of 140 judged; the first run had 6 |
| `no-avoided-words-in-messages` avoided words in commits and messages | 0 | 0 | 0 | 0 | 0 | 29 commits | 0 |
| `no-magic-adverbs` magic adverb | 0 | 0 | 0 | 0 | 1 commit | 0 | 0 |
| `no-promotional-language` advertising | 0 | 0 | 0 | 2 copy | 0 | 0 | 0 |
| `no-question-headings` heading as a question clause | 1 | 8 | 2 | 2 | 0 | 0 (3 rewritten) | 0 |
| `sentence-case-headings` heading in title case | 0 | 8 | 0 | 0 | 0 | 0 | 0 |
| `no-ornate-nouns` ornate noun | 0 | 0 | 0 | 1 copy | 0 | 0 | 0 |
| `plain-copula` `serves as` | 0 | 1 | 0 | 1 copy | 1 | 0 | 0 |
| `no-inflated-verbs` inflated verb | 0 | 0 | 0 | 1 copy | 0 | 0 (1 rewritten) | 0 |
| `no-worth-noting-phrases` lead-in | 0 | 0 | 0 | 1 copy | 0 | 0 | 0 |
| `no-figurative-jargon` figurative jargon | 0 | 1 | 0 | 1 copy | 0 | 0 | 0 |
| `no-stock-phrases` stock phrase of ai-slop | 0 | 0 | 0 | 0 | 0 | 0 | 0; the first run had 2, now `no-modal-need` |

`no-typographic-characters`, `no-emoji-in-messages`, `no-first-person-voice`, `no-self-announcement`,
`no-appeal-to-familiarity`, `plain-location-wording`, `no-suspense-transitions`, `no-patronizing-analogies`,
`no-imagine-openings`, `no-pedagogical-voice`, and `no-summary-announcement` have no finding after the tuning below. In
the first run, a sample of 30 of the `sentence-within-word-limit` findings was judged, and the findings on six blocks
that are not sentences counted as true: the command list of a Go doc comment, indented by a tab
(`mattermost-plugins/textcheck/main.go:4`); the usage texts and option tables of
`seuhd-infra/nas/acme/cert-install.sh:13`, `cert-renew.sh:17`, and `campus/scripts/deploy.sh:8`; the usage line of
`pi-mail/scripts/checks/session/calendar.mjs:2`, which `sentence-within-word-limit` joined with the next sentence; and
the table of inputs and outputs of `campus/scripts/generate-frontend-dtos.sh:5`. The two `no-stock-phrases` findings on
`need only` also counted as justified, although both use the main verb `need` with an object
(`campus/data/build.gradle.kts:22`, `mattermost-plugins/README.md:70`). The second round below removed these eight false
positives, and they are the only difference between the run of the branch and the first run. The copy in the table is
`pi-extension/writing-rules.md` of pi-mail, which `/ai-slop:init` generated from the rules of ai-slop and the trope
catalog, and which names the words that it avoids. The 29 commits of this repository use the figurative names that the
branch `wording` replaced. CI checks only the commits of a pull request.

The heuristic rules gave these candidates, which only the review skills judge:

| Rule | coffee-kitty | campus | mattermost | pi-mail | seuhd-infra | code-slop |
| --- | --- | --- | --- | --- | --- | --- |
| `no-negative-parallelism` negative parallelism | 0 | 0 | 1 | 1 | 0 | 0 |
| `no-punchy-fragments` fragments | 0 | 0 | 5 | 1 | 0 | 0 |
| `no-stakes-inflation` intensifiers | 0 | 12 | 0 | 1 | 0 | 2 |
| `no-compulsive-counting` counting | 0 | 7 | 6 | 5 | 1 | 4 |
| `no-vague-attributions` vague authority | 0 | 1 | 0 | 0 | 0 | 0 |
| `no-disguised-enumeration` ordinal openings | 0 | 0 | 0 | 1 | 0 | 0 |
| `no-repeated-openings` same openings | 22 | 18 | 26 | 9 | 0 | 27 |
| `no-bold-item-openings` bold first words | 0 | 45 | 5 | 10 | 1 | 4 |
| `no-false-ranges` false ranges | 0 | 0 | 0 | 0 | 2 | 0 |
| `no-hyphen-as-dash` hyphen as a dash | 0 | 0 | 0 | 2 | 0 | 0 |
| `no-modal-need` `need only` | 0 | 1 | 1 | 0 | 0 | 0 |

### Tuning of the writing rules

Each change below removed false positives of the first run, and no deterministic rule had to move to the heuristic
class:

- `no-typographic-characters` matched the whole range of arrows, so the shift key of pi-mail (U+21E7) counted. It now
  matches only the plain and the double arrows. A code span or a quotation that opens on one line and closes on the next
  hid nothing before, which exposed six ellipses in code spans of campus. Both now count as one word on the line that
  opens them.
- `no-typographic-characters` and `plain-location-wording` flagged the bad examples in the Vale fixtures of campus and
  in a test fixture of pi-mail. Test data directories, such as `fixtures` and `testdata`, now keep their wording.
- `sentence-within-word-limit` joined two sentences when the second started in lowercase, such as with a command or a
  package name, and a finding in a doc comment gave the line of `/**`. A sentence now ends at every mark before a
  space, except after `e.g.`, `i.e.`, `etc.`, `vs.`, and `cf.`, and the finding gives the line of the sentence.
- `no-first-person-voice` found the `I` of a quotation that a Go comment wraps over two lines, which the change of
  `no-typographic-characters` fixed too.
- `no-question-headings` flagged the question titles of the decision records of campus and of this repository. It now
  keeps a direct question and the title of a document.
- `sentence-case-headings` took the requirement ID in `FR-10 Raise Kitty Balance` of coffee-kitty for the first word,
  and a product name for title case. It now skips the IDs and counts a word as a proper noun when any Markdown file of
  the repository capitalizes it in the middle of a sentence. It reports a heading only when every other word is
  capitalized. A part in parentheses, as in `Spelling (American vs. British)`, and the title of a document, such as
  `AI Slop Review` or the name of a requirement of coffee-kitty, keep their capitals.
- `plain-copula` flagged `can serve as` in pi-mail, which does not replace a copula. It now matches only `serves as` and
  `stands as`.
- `no-inflated-verbs` leaves out `harness`, because a test harness is an established term, and the bare `leverage`,
  which is also a noun. `no-figurative-jargon` leaves out `gate`, `drift`, and `lands`, which have literal senses in the
  consumers, and a repository may add them to `[vocabulary.avoid]` as this repository does.

### Second round of tuning

The review of 2026-11-28 reproduced each false positive in a probe repository, and each fix has a test that failed
before it:

- `sentence-within-word-limit` and `no-typographic-characters` leave out code in a comment: a fenced block; a line
  indented by a tab, as Go writes a code block; a block that follows a blank line and is indented four spaces deeper
  than the text; and a commented-out declaration with its continuation lines. A table row, which has a gap of two spaces
  between two words, is a paragraph of its own, and so is the line after it. These rules turn the six blocks of the
  first run into rows. A `\n` in a message breaks the line, so a help text that a program prints gets rows too.
- A sentence ends after a URL, after a quotation that ends with its mark, and after `etc.` before a capital. A quote
  mark opens a quotation after a space and before a character. It closes an open quotation before a space or a
  punctuation mark, so a nested quotation stays one quotation, and the inch mark in `12"` opens none. An earlier version
  of this change ended the quotation at `pi-mail/pi-extension/writing-rules.md:408` at its nested quote and gave a
  `no-typographic-characters` finding. The version on the branch does not.
- `no-stock-phrases` keeps `need not`, and `need only` moves to the heuristic rule `no-modal-need`, because a list of
  words cannot distinguish the modal from the main verb with an object. Its two candidates are the two findings of the
  first run.
- Two judged hits of `sentence-within-word-limit` are close calls, and both count as meant:
  `pi-mail/hammerspoon/pi_mail/thread.lua:456` runs the options of a function into one sentence of 37 words, and
  `seuhd-infra/tests/nas-acme.bats:11` names the line after `Synology Inc.`, where `sentence-within-word-limit` splits a
  sentence of more than 50 words.
- The other changes of the round did not give a further hit in the five repositories. They cover the wider character
  ranges of `no-typographic-characters` and `no-emoji-in-messages`, commit trailers, exemption comments, HTML lines,
  GitHub alerts, and phrases across a line break or a hyphen.

### Glossary check

`code-slop glossary --check` ran over the four repositories that have a glossary. In campus, it left out the records
that the scope paragraph of campus names (`CHANGELOG.md`, `doc/20*.md`, and `doc/adr/*`):

| Repository | Violations | Uses in one sense | Identifiers | Head nouns | Without an entry | Definitions |
| --- | --- | --- | --- | --- | --- | --- |
| coffee-kitty | 0 | 325 | 127 | 62 | 100 | 1 |
| campus-coffee-consumption | 1 | 949 | 469 | 271 | 100 | 7 |
| mattermost-plugins | 1 | 345 | 123 | 738 | 100 | 2 |
| pi-mail | 0 | 174 | 9 | 242 | 100 | 0 |

The table holds the run of 2026-11-28 on the same commits as the writing rules above. The check reads the prose of a
file as the writing rules do, without quotations, blockquotes, and the lines of an exemption comment for
`no-avoided-words-in-markdown` or `no-avoided-words-in-comments`, so fewer uses count than in the first run. It checks a
definition as `scan_glossary.py` of ai-slop does. The first run gave six candidates for a definition that repeats its
term or for two definitions that use each other's term, and this run does not. Each of the six names a term inside a
longer term of the same glossary, such as `bean` in `bean catalog` of campus and `device` in `device token` of
mattermost-plugins.

The violation of campus is `stream membership` in a test comment (`LoggedEntityTypeTest.kt:7`), which the row
`| membership | all users | Retired. |` of its glossary avoids in every sense. The row means the set of all users, so
the defect is in the scope of the row. With the scope `For the set of all users.`, the use becomes a candidate that a
reviewer judges. The violation of mattermost-plugins is `approval`, a term of the glossary that its table of vocabulary
to avoid also lists. The first run had three more violations in campus. `event store` matched the verb in
`an event stores`, and a word of the glossary now matches as a whole word, as every avoided word does. `system` of
campus, which the glossary avoids only in lowercase, no longer counts as the term `SYSTEM`. Because the candidates are
many, the check lists the five most used phrases per term and the hundred most used compounds without an entry.

### Texts from agent sessions

The hooks of the branch `text-hooks` also check the texts of a session, which the catalog names as the kinds `post`,
`brief`, `report`, and `reply`. `code-slop writing --as <kind> --candidates` read the texts that the measurement on
that branch collected, with the configuration of this repository: 196 pull request descriptions of coffee-kitty and
campus as posts, 198 briefs, 595 replies, and 32 Markdown files that a session wrote, as documents.

| Rule | Posts | Briefs | Replies | Written files | False positives |
| --- | --- | --- | --- | --- | --- |
| `no-typographic-characters` typed characters | 24 | 10 | 20 | 4 | 0; the arrows of a statechart that a text talks about are justified |
| `no-self-announcement` announcement | 10 | | | | 0 after the tuning below |
| `no-question-headings` heading as a question clause | 7 | 2 | 6 | 2 | 0 |
| `plain-location-wording` `lives in` | 0 | 1 | 1 | 0 | 0 |
| `plain-copula` `serves as` | 0 | 0 | 2 | 0 | 0 |
| `no-avoided-words-in-messages` avoided words, candidates | 37 | 89 | 74 | | names of branches and checks of other projects |

The first run of that branch found false positives of three rules, which this branch now handles:

- `no-self-announcement` matched `This PR replaces #162`, `This PR supersedes`, and `This PR is its own test`. It now
  leaves out a sentence that relates the change to another change, and the forms of *to be* and *to have*. Its ten
  remaining findings in posts are all announcements of the change, as in `This PR moves`.
- `no-avoided-words-in-messages` matched the rows of tables that list the avoided words, and the noun in
  `the surface that students see`. A table with the first header Avoid now quotes its words.
  `no-avoided-words-in-messages` gives candidates in posts, briefs, reports, and replies (`candidate-kinds` of the
  rule). These texts use such nouns and name the branches and checks of other projects, such as the branch `gates`,
  which keep their names.
- `sentence-case-headings` matched `Spelling (American vs. British)`. A part in parentheses no longer counts, and
  `sentence-case-headings` gives candidates in session texts, because no Markdown files around them show which words
  are proper nouns.

### Third-party text and public repositories

The overfitting review of 2026-11-29 ran the writing rules over text that the tuning above never read and found false
positives of `no-first-person-voice`, `no-magic-adverbs`, `no-promotional-language`, `no-question-headings`,
`plain-location-wording`, `plain-copula`, `no-inflated-verbs`, and `no-figurative-jargon`. The branch `fix-overfit-text`
removed their causes, and `code-slop writing --candidates` then ran read-only with the jar of 6e0ec74f and with the jar
of the branch, with the same configuration, over four groups of text:

| Group | Text |
| --- | --- |
| third-party | the 97 Markdown files of `docs/` of Homebrew/brew f0d978b35c and the commits of `HEAD~100..HEAD`, the Markdown files of oh-my-zsh c014070 and its last 100 commits, and 13 Go modules, such as testify, logrus, go-cmp, and uuid |
| holdout | the last 200 commits and the files of spring-petclinic-kotlin 9823b3a, okio f0e3f47, mattermost-plugin-github a4650a1, cobra adbc881, zod d40c329, swift-argument-parser d225b6f, rbenv 07e9b1e, and requests 3c7baaa |
| unseen | the last 100 commits and the files of hallucite 21c76a6, code-quality-mentor 83035cb, ai-slop-skill 2f90fa8, pymarkdown-skill b1aef99, and lecture-cut ecfe9ee9, which the group wrote and the tuning never read |
| consumers | the five consumers at coffee-kitty b8fb740, campus 7c3ddf9e, mattermost-plugins dd58a65, pi-mail aaed429, and seuhd-infra 406e72a |

lecture-cut left out the tables of `checks/overlay-scan.md` and the reports `courses/**/report.md`, which its programs
write, and mattermost-plugins and pi-mail left out the paths of the runs above. Claude Code judged every deterministic
hit outside the consumers, except those of `no-typographic-characters` and `sentence-within-word-limit`: For
`no-typographic-characters` it read every arrow and ellipsis and a random sample of 30 of the quotes and dashes (seed
2026), and for `sentence-within-word-limit` a random sample of 20 of the 91 hits of the holdout. The table holds the
deterministic findings with the jar of 6e0ec74f and with the jar of the branch, and the candidates that the changes
added:

| Rule | Third-party | Holdout | Unseen | Consumers |
| --- | --- | --- | --- | --- |
| `no-typographic-characters` | 172 -> 165 | 677 -> 673 | 158 -> 152 | 1 -> 1 |
| `no-emoji-in-messages` | 1 -> 0 | 37 -> 35 | 0 -> 0 | 0 -> 0 |
| `sentence-within-word-limit` | 42 -> 26 | 91 -> 89 | 177 -> 165 | 583 -> 583 |
| `no-first-person-voice` | 4 -> 0 | 35 -> 23 | 321 -> 4 | 0 -> 0 |
| `no-self-announcement` | 0 -> 0 | 18 -> 18 | 0 -> 0 | 0 -> 0 |
| `no-magic-adverbs` | 1 -> 1 | 12 -> 6 (+6 candidates) | 10 -> 5 (+5 candidates) | 1 -> 0 (+1 candidate) |
| `no-appeal-to-familiarity` | 0 -> 0 | 11 -> 0 (+11 candidates) | 0 -> 0 | 0 -> 0 |
| `no-promotional-language` | 2 -> 1 (+1 candidate) | 3 -> 0 (+3 candidates) | 3 -> 0 (+2 candidates) | 2 -> 0 (+2 candidates) |
| `no-question-headings` | 17 -> 8 | 11 -> 11 | 21 -> 21 | 13 -> 12 |
| `sentence-case-headings` | 11 -> 0 (+11 candidates) | 43 -> 0 (+45 candidates) | 0 -> 0 | 8 -> 0 (+8 candidates) |
| `plain-location-wording` | 7 -> 0 (+7 candidates) | 12 -> 0 (+12 candidates) | 6 -> 0 (+5 candidates) | 1 -> 0 (+1 candidate) |
| `no-suspense-transitions` | 1 -> 1 | 0 -> 0 | 0 -> 0 | 0 -> 0 |
| `no-ornate-nouns` | 1 -> 1 | 0 -> 0 | 2 -> 1 | 1 -> 0 |
| `plain-copula` | 5 -> 3 (+2 candidates) | 1 -> 1 | 4 -> 1 (+3 candidates) | 3 -> 1 (+2 candidates) |
| `no-inflated-verbs` | 7 -> 5 | 8 -> 4 (+2 candidates) | 5 -> 4 | 1 -> 0 |
| `no-worth-noting-phrases` | 3 -> 3 | 2 -> 2 | 1 -> 1 | 1 -> 1 |
| `no-pedagogical-voice` | 1 -> 1 | 4 -> 4 | 0 -> 0 | 0 -> 0 |
| `no-figurative-jargon` | 2 -> 1 | 18 -> 8 | 2 -> 1 | 2 -> 1 |
| `no-stock-phrases` | 0 -> 0 | 1 -> 0 (+1 candidate) | 3 -> 0 (+3 candidates) | 0 -> 0 |

After the changes, Claude Code did not find a false positive among the deterministic findings, and these hits count as
meant:

- `sentence-within-word-limit` drops in the Go modules from 42 to 26, because a license notice no longer counts as
  comment text (Comment rules on third-party code, below), and the other hits are sentences of more than 35 words.
- The typed characters of `no-typographic-characters` are a convention of plain text, and the hits are typographic
  quotes, dashes, arrows, and ellipses in prose, also in text that people wrote years ago, such as the apostrophes of
  Homebrew and okio.
- `no-first-person-voice` and `no-self-announcement` find the first person and the announcement of a change also in the
  commits of people, such as `I could never reproduce this myself` of rbenv and `This patch adds` of cobra. Both rules
  apply to the text of a commit message, so these hits are meant.
- Two hits are unmarked words in a style guide: `notably,` (`no-worth-noting-phrases`) in
  `rules-general.md:53` and `landscape` (`no-ornate-nouns`) in `rules-rationale.md:117` of ai-slop-skill. A style guide
  that lists the words that it restricts should go into `[writing] exclude`, as the copy of ai-slop in this repository
  does.

The changes that removed the false positives:

- `no-first-person-voice` needs a verb after the pronoun I, so `Part I`, `func(T, I) bool`, and the Unicode name
  `LATIN SMALL LETTER I` pass.
- `no-question-headings` keeps a heading that ends with a question mark, and a heading in which an auxiliary verb in any
  case, also with not, follows the question word, as in `How Has This Been Tested?` and
  `Why don't you rewrite Homebrew in Rust to make it faster?`.
- A word of a list that also has a literal or a technical sense gives a candidate (`candidate-words`): `quietly`
  (`no-magic-adverbs`) for the volume of speech in lecture-cut, `seamless`, `elegant`, and `cutting-edge`
  (`no-promotional-language`), `lives in` (`plain-location-wording`), `stands as` (`plain-copula`) in
  `stands as a candidate`, `a classic` (`no-appeal-to-familiarity`) in the classic OAuth app of GitHub and the classic
  API of zod, and the bare `delve` (`no-inflated-verbs`) for the debugger Delve. `plain-location-wording` fails on
  `actually lives`, and `no-inflated-verbs` on `delve into`.
- `no-inflated-verbs` leaves out the noun `utilization`, and `no-figurative-jargon` leaves out `escape hatch`, which
  this repository keeps in its `[vocabulary.avoid]`.
- A quotation in single or typographic quotes keeps its words, and `no-typographic-characters` still finds the
  typographic quotes. A line or a passage in a language other than English keeps its words and its typography, such as
  the German transcripts of lecture-cut.
- In a table of short labels, the first column names its words instead of using them, such as the prompt symbols of
  oh-my-zsh and the table of restricted words of ai-slop. The text of `<kbd>` is code, as in `<kbd>→</kbd>` of
  zsh-autosuggestions.
- `no-emoji-in-messages` finds an emoji by its Unicode properties, so the ballot X that `brew info` prints passes, and
  an emoji after an article names the symbol, as in `a ⚠️ entry` of zod. The word rules keep a sentence with a BCP 14
  keyword, such as `Implementations SHOULD utilize UUID version 7` of uuid.
- `sentence-case-headings`, the sentence case of headings, and `no-stock-phrases`, the plain forms of the phrases of
  ai-slop, state conventions that people who write title case or `need not` do not follow, such as the 43 headings of
  the holdout. They give candidates until `[writing] conventions` names them, as `config/code-slop.toml` does.

## Writing rules in the hooks

The deterministic writing rules of the branch `writing-rules` (working tree on 2026-11-27 at 22:30) ran read-only over
texts of the kinds that the hooks check, each kind with the rules that
[design.md](design.md#rules-per-kind-of-text) lists for it:

- the last non-merge commits, up to 200, of the five consumers on `main` and of code-slop on `integration` (c55e1c1),
  without the commits of Dependabot, with `commit` in `[writing] kinds` and the configuration of each repository;
- the titles and descriptions of the pull requests of the two consumers on GitHub (`gh pr list --state all`), without
  those by Dependabot and Qodana, as posts;
- the briefs (the inputs of `Agent` and `SendMessage`) and the replies (the text of the assistant) of the session that
  planned code-slop, and the 32 Markdown files that its `Write` calls created, with the configuration of code-slop. The
  repository keeps only counts and rules, and no text of the session.

A hit is a finding of a rule. A false positive is a hit that the principle of the rule does not cover: a word of the
avoided vocabulary in a sense that the vocabulary does not avoid, a capital that the sentence case keeps, or a sentence
that names a pull request because it is about the pull request. A justified hit is one that the principle covers and
the writer keeps on purpose, such as an arrow character that the text talks about, which a code span or an exemption
comment allows. A rule blocks a kind of text in a hook only if it had no false positive in that kind, and
`plugins/code-slop/hooks/texts.toml` lists these rules.

| Texts | Count | Hits by rule |
| --- | --- | --- |
| commits of coffee-kitty (b8fb740) | 113 | none |
| commits of campus-coffee-consumption (80944ccf) | 170 | none |
| commits of mattermost-plugins (dd58a65) | 200 | none |
| commits of pi-mail (dafe4b7) | 150 | none |
| commits of seuhd-infra (a03508d) | 106 | `no-magic-adverbs` 1 |
| commits of code-slop (c55e1c1) | 200 | `no-avoided-words-in-messages` 22 |
| pull requests of coffee-kitty and campus | 45 | `no-typographic-characters` 24, `no-self-announcement` 18, `no-question-headings` 7 |
| briefs | 198 | `no-avoided-words-in-messages` 91, `no-typographic-characters` 10, `no-question-headings` 2, `plain-location-wording` 1 |
| replies | 595 | `no-avoided-words-in-messages` 75, `no-typographic-characters` 20, `no-question-headings` 6, `plain-copula` 2, `sentence-case-headings` 2, `plain-location-wording` 1 |
| Markdown files written in the session | 32 | `no-avoided-words-in-messages` 50, `no-typographic-characters` 5, `no-question-headings` 2, `sentence-case-headings` 2 |

| Rule | Kind | Hits | False positives | Justified | Decision |
| --- | --- | --- | --- | --- | --- |
| `no-avoided-words-in-messages` | commit | 22 | 0 | 0; the names that code-slop renamed later, such as `escape hatch` and `gate` | deterministic |
| `no-magic-adverbs` | commit | 1 | 0 | 0; `skip quietly` | deterministic |
| `no-typographic-characters` | post | 24 | 0 | 0; em dashes, arrows, and a dash for an empty cell of a table | blocks |
| `no-self-announcement` | post | 18 | 8: `This PR replaces #162` (5), `This PR supersedes` (2), `This PR is its own test` | 0 | note |
| `no-question-headings` | post | 7 | 0 | 0 | blocks |
| `no-typographic-characters` | brief | 10 | 0 | 6: the arrows of the labels of a statechart, which the brief talks about | blocks |
| `no-avoided-words-in-messages` | brief | 91 | 1: `the visible surface` as a noun | many: names of other repositories, such as `drift check` | note |
| `no-question-headings`, `plain-location-wording` | brief | 3 | 0 | 0 | block |
| `no-typographic-characters` | reply | 20 | 0 | 13: the arrows of a statechart and `(→)` as the topic | note, as every rule |
| `no-avoided-words-in-messages` | reply | 75 | 1: `Visible surface` | names such as the branch `gates` and the `request gate` of campus | note |
| `sentence-case-headings` | reply, written file | 4 | 2: `American vs. British` | 0 | note |
| `no-avoided-words-in-messages` | written file | 50 | 43: the tables of the avoided words and `the surface that students see` | 0 | note |
| `no-question-headings`, `plain-location-wording`, `plain-copula` | reply, written file | 11 | 0 | 0 | block in posts and briefs |

No rule with a hit on commit text had a false positive there, so no rule for commits becomes heuristic. The heuristic
rules gave 249 candidates, mostly `no-bold-item-openings` (bold first words of list items, 174) and
`no-stakes-inflation` (`critical` and similar words, 35). The three `no-stakes-inflation` candidates in the commits of
campus are advisory severities. The candidates stay notes for the review skills. The deterministic rules that apply to
posts and briefs and had no hit in any of these texts block as well, because the measurement did not find a false
positive of them: `no-magic-adverbs`, `no-appeal-to-familiarity`, `no-promotional-language`, `no-suspense-transitions`,
`no-ornate-nouns`, `no-patronizing-analogies`, `no-imagine-openings`, `no-inflated-verbs`, `no-worth-noting-phrases`,
`no-pedagogical-voice`, `no-figurative-jargon`, and `no-stock-phrases`. A reply never blocks, so every finding in it is
a note.

### Sessions with the text hooks

On 2026-11-27, one `claude -p` session per part (Claude Code 2.1.332, model Haiku 5.5) ran in a scratch repository with
all parts turned on, a jar built from `text-hooks` with the writing rules of `writing-rules`, and a fake `gh` on the
`PATH` that only records its arguments:

- Edits and commits: the hook after `Write` returned `no-typographic-characters` for an em dash in `docs/notes.md`, and
  the agent replaced it. After `git commit`, the commit check returned `no-self-announcement` for
  `This commit adds the notes`, and the agent amended the commit. In a second session the agent kept the em dash, and
  the Stop hook blocked the end of the turn once and then let it end with the finding, as `stop-blocks` allows.
- Posts: `gh pr create` with an em dash in the body was refused with `no-typographic-characters`, and the agent posted
  the corrected body. When the agent sent the identical `gh issue comment` again, the hook answered `ask`, which
  `claude -p` denies, and the fake `gh` recorded nothing.
- Briefs and reports: a brief with an em dash was refused twice while it still had one. The classifier of the auto mode
  of Claude Code refused its exemption comment, and the brief with a hyphen went through. A subagent with `serves as` in
  its report was refused once at `SubagentHandback` and sent the identical report again, which went through with a
  note.
- Replies: a reply with an em dash and `gate` ended without a block, and the next prompt of the session got the
  additional context `code-slop: The previous reply has 2 findings of the writing rules of this repository:` with both
  findings, which the transcript shows as `hook_additional_context`.

The recorded events of Codex 0.172 show that it denies a call on `"deny"`, runs it without asking on `"ask"`, and
gives `additionalContext` to the model, so Codex gets the note instead of the question.

## Writing rules for instructions and briefs

The branch `instruction-rules` added the kind `instruction` and the rules `sentence-within-word-limit`,
`no-personification`, `one-point-per-long-sentence`, `no-light-verb-phrases`, `no-passive-without-actor`,
`no-list-announcement`, and `define-abbreviations` for instructions and briefs. On 2026-11-29,
`code-slop writing --candidates` of that branch ran read-only over these texts:

- the skills, `AGENTS.md`, `CLAUDE.md`, and the prose fields of the catalogs of code-slop (6e0ec74f, with
  `--kinds instruction`);
- the skills, `AGENTS.md`, and `CLAUDE.md` of ai-slop-skill (2f90fa8), and its rule files `shared/rules-*.md` with
  `--as instruction`;
- `AGENTS.md`, `CLAUDE.md`, and `.claude/rules/` of the branches of the five consumers that switch to code-slop:
  coffee-kitty (d811316), campus-coffee-consumption (b3f255e7), mattermost-plugins (d74a4b7), pi-mail (09d643a), and
  seuhd-infra (4a3ab12);
- the 94 briefs of the Agent tool in the session that built this branch, with `--as brief` in an empty repository,
  so that no glossary defined an abbreviation.

A true finding is one that the principle of the rule covers. A false finding is one on text that the rule does not
target, such as a word in capitals that is not an abbreviation. The repository keeps only the counts, and no text of the
session.

| Rule | code-slop | ai-slop | coffee-kitty | campus | mattermost | pi-mail | seuhd-infra | Briefs |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `sentence-within-word-limit` more than 35 words | 72, now 0 | 137 | 6 | 136 | 37 | 2 | 0 | 169 |
| `no-personification` a thing as the actor | 3, now 0 | 0 | 0 | 0 | 0 | 0 | 0 | 0 |
| `one-point-per-long-sentence` 26 to 35 words | 164, now 192 | 269 | 38 | 235 | 80 | 5 | 1 | 264 |
| `no-light-verb-phrases` light verb and noun | 3, now 1 | 2 | 1 | 1 | 0 | 0 | 0 | 6 |
| `no-passive-without-actor` passive without actor | 57, now 56 | 220 | 6 | 92 | 47 | 2 | 1 | 199 |
| `no-list-announcement` colon setup | 0 | 1 | 0 | 1 | 0 | 0 | 0 | 4 |
| `define-abbreviations` abbreviation | 29, now 9 | 40 | 24 | 80 | 15 | 2 | 1 | 167 |

| Rule | Judged | False | Decision |
| --- | --- | --- | --- |
| `sentence-within-word-limit` | all 72 of code-slop, 25 of the consumers, 20 of ai-slop and the briefs, and 40 more of the briefs | 0 | fails in `instruction`, refuses a brief |
| `no-personification` | every hit: 3 of code-slop | 0 | fails in `instruction`, refuses a brief |
| `one-point-per-long-sentence` | 20 | 9 with one point, which the rule keeps | candidate |
| `no-light-verb-phrases` | all 13 of the first run | 9: a causative `make`, as in `make a failing check pass`, and `give` with two objects | candidate |
| `no-passive-without-actor` | 20 | 9: an adjective such as `is untrusted`, an idiom such as `what is left`, or an unknown actor | candidate |
| `no-list-announcement` | all 6 | 2: `They` after the sentence that names its subject | candidate |
| `define-abbreviations` | every distinct abbreviation of 338 hits | 4: `IntelliJ IDEA` twice, the level `AA` of WCAG, and the graph format `DOT` | candidate, deterministic after the keys (below) |

The first run found false findings that the tuning removed. Each change has a test that failed before it:

- `no-personification` matched a denial that states the rule, as in `a repository cannot fix anything` in two briefs,
  and the command `Record changes to` of mattermost-plugins. It now leaves out a modal with not and a singular noun
  without an article. A probe over the other Markdown files of the repositories found three nouns after a preposition,
  as in `a change of the template changes the check`, and `no-personification` now leaves out a noun after a
  preposition.
- `define-abbreviations` matched the key words of RFC 2119, the methods of HTTP, the levels of a log, a key word of the
  configuration of TLC such as `INVARIANT`, and an identifier with a hyphen such as `CC-BY-4.0`. The list `capitals`
  names the words that a convention writes in capitals, a word of more than five letters is no abbreviation, and an
  identifier with a hyphen keeps its name. The four false findings that remain are names in capitals, which a list of
  words cannot distinguish from an abbreviation, so `define-abbreviations` gives candidates. A repository can define
  such a name in its glossary.

Every rule for documents also lists the kind `instruction`. These rules did not give a finding in the prose fields of
the code-slop catalogs. In the other instructions, they gave the same findings as in the documents of the measurement
above, such as `sentence-case-headings` in the rules of campus. In the briefs, `no-typographic-characters`,
`no-question-headings`, and `no-figurative-jargon` gave true findings, such as `escape hatch`.

The findings in code-slop are rewritten, and `gradle check` passes with `instruction` in `[writing] kinds`. The
remaining `define-abbreviations` candidates in code-slop were the old rule IDs, such as `CM13`, which the rule keys
replaced. The rewrite split long sentences into sentences of 26 to 35 words, so `one-point-per-long-sentence` has
more candidates than before.

On 2026-12-10, `no-passive-without-actor` matched a compound adjective after a form of *be*, as in `must be read-only`
in three skills, and it now leaves out a word before a hyphen. Over the skills, `AGENTS.md`, `CLAUDE.md`, the README,
and `docs/`, its candidates went from 11 to 8, and the three that are gone are these adjectives.

### Abbreviations after the rename to rule keys

The rule keys removed the old IDs from the instructions, and `define-abbreviations` became deterministic, so it fails
in `instruction` and refuses a brief. A name in capitals inside a term or a variant of the glossary now counts as
defined, such as `TLA+` in `TLA+ model` of mattermost-plugins. On 2026-11-29, `code-slop writing --candidates` of the
branch `rename-keys` ran again over the texts above, at the same commits, with code-slop at that branch. A false hit is
a name in capitals that is no abbreviation. A rule ID of another tool, such as `MD038` of markdownlint, counts as a true
hit, as the old IDs of code-slop did.

| Texts | Hits before | Hits after | False hits |
| --- | --- | --- | --- |
| code-slop | 9 | 0 | 0 |
| ai-slop | 40 | 41 | 5: the bibliography `DBLP` |
| coffee-kitty | 24 | 19 | 4: the model checker `TLC` twice, the mutation tool `PIT`, and `IDEA` of IntelliJ IDEA |
| campus | 80 | 77 | 9: the character `NUL` three times, `TLC`, `IDEA`, the tool `PMD`, `GNU`, the level `AA` of WCAG, and `ES2022` |
| mattermost | 15 | 14 | 2: `TLC` twice |
| pi-mail | 2 | 2 | 1: `TLC` |
| seuhd-infra | 1 | 1 | 0 |
| briefs, in an empty repository | 167 | 167 | 43: `PIT` 28 times, `TLC` 12 times, `NUL`, the graph format `DOT`, and the algorithm `A256GCM` of JWE |
| briefs, with the glossary of code-slop | | 56 | 3: `NUL`, `DOT`, and `A256GCM` |

Each false hit is a name that a glossary can define, as the glossary of code-slop defines `PIT` and `TLC`. No consumer
has `instruction` in `[writing] kinds`, so the hits in its instructions do not fail a check, and its briefs are checked
against the glossary of the repository.

## Personification

On 2026-12-06, `code-slop writing` of the branch `feat/personification` ran read-only over the comments, documents,
instructions, and messages of five repositories. A true finding gives a thing a feeling, a thought, a choice, or speech,
or a program a feeling or a thought, according to the principle of `no-personification`. The repository keeps only the
counts, and no text of these repositories.

The first versions of the rule counted every noun that no list named as a thing. Eight samples of 30 findings each had
1 to 14 false findings, and nearly every one was a noun for a text or a program that the lists lacked, such as
`source`, `hint`, or `instance`. Each fix of a list exposed the next gap, so the rule now reports only the nouns in its
lists of things, acts, programs, and texts. These versions also gave 1,951 candidates in the five repositories and 294
in code-slop, which the rule no longer gives.

| Text | Commit | Findings | False |
| --- | --- | --- | --- |
| pi-mattermost | 9fe4c7e | 24 | 0 |
| mattermost-plugins, with `[writing] kinds` in a copy of its configuration | 952ca11 | 59 | 0 |
| campus-coffee-consumption | c3674af4 | 12 | 0 |
| pi-mail | 8dda33b | 13 | 0 |
| seuhd-infra | 9352bc4 | 2 | 0 |
| 112 briefs of the session, with `check-text --kind brief` | | 3 | 0 |
| code-slop | | 0 | 0 |

Each of the 110 findings of the five repositories was judged, not a sample. A true finding follows the classes of the
rule, so a setting, a field, or a location counts as a thing, and a session or a build as a program or an act. One
finding is a denial in a report of a request of a reader, which the rule counts, following its principle.

| Version of the rule | Judged | False | Cause and fix |
| --- | --- | --- | --- |
| Closed list, sample 1 | 30 | 1 | `call` before `the` and a code span, the call of a function |
| Closed list, sample 2 | 24 | 1 | A relative clause with `than` between the subject and the verb |
| After the review of the change | 110, every finding | 0 | |

The review of the change removed the nouns that also name a person, such as `client`, `server`, or `agent`, moved
`record` and `update` to the list of texts, and put `run`, `retry`, `build`, and other acts into a class of their own.
The rule counts a form with `-s` that is also a plural noun, such as `names`, only before a determiner, a pronoun, or a
code span, and `call` only in the frame `call X Y`. A review of pi-mattermost and mattermost-plugins at 302db69 and
325ed95 and earlier marked 43 cases as personification, and the rule finds 10 of them. It misses 13 in table rows; 7
acts, such as `clears`; 4 with a code span as the subject; 2 with an act, such as `run`, as the subject of a verb of
speech; 2 with a noun that no list has, such as `prompt`; 2 in messages that no check reads; 1 with `names` before
`as`; 1 bare noun after `that`; and 1 test name. The other 34 cases, which the review marked as no personification,
do not give a finding.

## Work for later

On 2026-12-07, `check-text` of the branch `feat/no-deferred-work`, with `[session] deferred-work = true`, ran over
8,423 texts: the final replies of the turns and the final reports of the subagents in the transcripts of the last 30
days on the machine of the maintainer, 6,905 replies and 1,518 reports. The repository keeps only counts, and no text of
the transcripts.

A count of single words showed that no word is a sure sign of work for later. `follow-up` is often the name of a
feature, such as a follow-up message, and `later` is often a time in the past, as in `a later commit`. The first
versions of the detector therefore gave a finding only where they were sure, as ADR 014 requires of a deterministic
rule. A false finding is a finding on an item or a sentence that does not leave work for later, such as a fact, a
question to the user, or the work of another session. A finding on an item or a sentence that names one of the reasons
of the rule in other words is false as well. Each finding was judged in the text around it.

| Version of the detector | Findings | False |
| --- | --- | --- |
| Labels of remaining work, a short list of reasons, and every item | 99 | 64 |
| Labels of undone steps and of open points, and items that state an undone step or are noun phrases | 28 | 16 |
| The reasons in the paragraph after a list, running work, items that wait, and the sentences of `patterns` | 12 | 0 |
| Only the labels and the sentences that name a later time | 6 | 0 |
| Labels of a later time and sentences in the first person, with the reasons of the paragraph | 1 | 0 |

Three adversarial reviews wrote texts outside the corpus that gave false findings with the versions that had none in
the corpus: a plan that the user asked for or the plan of a release, the history of earlier pull requests, the steps of
the user or of another person, a step that waits for CI, a list of an earlier handover, and reported speech. Whether
such a text leaves work of the agent for later depends on its meaning, and the last version found only 1 deferral in
8,423 texts. The detector therefore finds candidates now, and the agent answers a question about them (ADR 019). The
cost of this design is the share of texts with a question, because each of them takes one more round. The user set the
limit at 15% of the replies.

The forms of the first set were `later PR` and the other later pull requests, sessions, versions, and releases, the
next or a separate pull request or session, `for later`, `for now`, `follow-up`, `Next steps`, `still to do`,
`not done`, `remaining`, `open items`, `TODO`, `left for you`, `out of scope`, `deferred`, and `postponed`. They gave a
question for 813 replies (11.8%) and 80 reports (5.3%). In a random sample of 50 of these texts (seed 20261207), 5
leave work of the agent for later without a reason. Of 50 texts without a question, 3 do, and 1 more is in doubt. The
forms `I did not check` and `are left.` find all 3 of them, so the rule now has these forms too, together with a future
version or release. The final set also reads the answer `No passage leaves work for later` as no open work
(`negations`), and a text before a colon, as in `The comment of the reviewer:`, as reported speech.

| Form | Texts with a question |
| --- | --- |
| `remaining` | 269 |
| `I did not check`, `I haven't run`, and the other undone steps in the first person | 213 |
| `TODO` | 133 |
| `open items`, `open points`, `open tasks` | 125 |
| `follow-up` | 108 |
| the next, a separate, or a follow-up pull request or session | 72 |
| `for later`, `for now` | 57 |
| a later pull request, session, version, release, commit, or round | 51 |
| `Next steps` | 46 |
| `is left.`, `are left.` | 41 |
| `not done` | 40 |
| `left for you` | 27 |
| `deferred`, `postponed` | 25 |
| `still to do` | 21 |
| `out of scope` | 6 |
| a future version or release | 5 |

A text counts once for each form that it has, and an item counts for the form of its label. With the final set, 994
replies (14.4%) and 111 reports (7.3%) get a question, 1,105 of the 8,423 texts. In a new random sample of 50 texts
with a question (seed 20261207), 5 leave work of the agent for later without a reason: a list of the next work for a
fresh session, a test that the agent did not write, a lookup and a check that it did not do, and a diff that it asked
about instead of making it. The other 45 name a reason, such as running work, a decision or an action of the user, or
a rule, or they name a later time or open work in another sense, such as the remaining branches of a repository. In a
random sample of 50 texts without a question, 1 leaves work for later: a remark that a slide could get one more line,
which the agent did not add. The review skills judge such texts.

After a review, `negations` counts a negation only in the same clause as the form.
`No test fails, and I'll fix the docs in a later PR` now gets a question, and `no unreachable object is left` gets none.
With this set, 986 replies (14.3%) and 113 reports (7.4%) get a question, 1,099 of the 8,423 texts. The result differs
from that of the set of the samples above in 10 texts: 8 replies with a negation of `left` in the clause of the form,
and 2 reports with a negation in another clause.

## Comment rules on third-party code

The review of 2026-11-29 found that the comment rules flag the license notices and the directives of common tools in
code that the consumers did not write. It also found that the limit of `short-doc-comment` came from the doc comments
of the consumers. On the same day, `check-comments` ran read-only before and after the fixes, with all seven languages
in `[comments] languages` and without `**/_vendor/**`, as `configs/comments-own.toml` of the review sets it. The
vendored Python ran with `[comments] languages = ["python", "shell"]`. The corpora were:

- 267 Go files of 13 modules of `~/go/pkg/mod`, such as testify, logrus, go-cmp, and go-plugin;
- the 369 vendored Python files of pymarkdown-skill (`src/_vendor`), such as pymarkdown, wcwidth, and yaml;
- 397 JavaScript files of 20 npm packages, such as lru-cache, semver, and marked, only for the doc comments;
- eight public repositories that no agent of the group wrote, each a clone of about 200 commits: spf13/cobra
  (adbc881), square/okio (f0e3f47), apple/swift-argument-parser (d225b6f), colinhacks/zod (d40c329),
  mattermost/mattermost-plugin-github (a4650a1), spring-petclinic/spring-petclinic-kotlin (9823b3a), rbenv/rbenv
  (07e9b1e), and psf/requests (3c7baaa).

| Corpus | `comment-is-a-pointer` | `short-doc-comment` | On a license notice | On a directive |
| --- | --- | --- | --- | --- |
| 13 Go modules | 1,383 -> 1,170 | 217 -> 0 | 160 -> 0 | 39 -> 0 |
| vendored Python | 7,114 -> 6,085 | 1 -> 0 | 6 -> 0 | 1,036 -> 13 |
| swift-argument-parser | 928 -> 577 | 166 -> 0 | 174 -> 0 | 209 -> 30 |
| zod | 4,869 -> 4,860 | 20 -> 0 | 0 | 10 -> 0 |
| mattermost-plugin-github | 809 -> 640 | 12 -> 0 | 167 -> 0 | 2 -> 0 |
| requests | 574 -> 572 | 0 | 1 -> 1 | 2 -> 0 |
| rbenv | 46 -> 46 | 10 -> 0 | 0 | 0 |
| cobra | 512 -> 473 | 11 -> 0 | 36 -> 0 | 4 -> 0 |
| spring-petclinic-kotlin | 79 -> 55 | 10 -> 0 | 25 -> 0 | 1 -> 0 |
| okio | 1,658 -> 1,318 | 144 -> 0 | 307 -> 0 | 37 -> 0 |

`short-pointer` had no finding before or after. A finding on a license notice is a finding in a comment that holds a
copyright line, an SPDX line, or the text of a license. A finding on a directive is a finding on the line of a tool
directive that the profiles now name, such as `// swift-format-ignore`, `/* ktlint-disable */`, `// +build`, or
`# pylint:`. The remaining 43 findings on a directive are groups in which a comment follows the directive, such as
`// swift-format-ignore: NeverForceUnwrap` above `// Statically known valid raw value.`, and `comment-is-a-pointer`
means that comment. The remaining finding on a license notice is `docs/conf.py:204` of requests, a comment about the
copyright line of the documentation, which `comment-is-a-pointer` means. In the Go modules, the generated files, such as
the assertion functions of testify, held 28 findings of `comment-is-a-pointer` and 49 of `short-doc-comment`, and the
check now leaves these files out.

A sample of 22 of the remaining `comment-is-a-pointer` findings, two or three per repository, holds 20 comments that
state a step, a reason, or a value, such as `// Pass an array to subcommands to set up a nested tree of subcommands.`,
which the pointer convention of `comment-is-a-pointer` moves out of the code. The other two are in `gradlew` of
spring-petclinic-kotlin, a copy of the Gradle wrapper, which `[comments] exclude` leaves out. These repositories do not
follow the convention, so only `[comments] languages` turns on `comment-is-a-pointer`, `short-pointer`, and
`short-doc-comment`. With only `[writing] kinds = ["comment"]`, the eight repositories do not get a finding of these
rules.

### Doc comment length

`check-comments` with `max-doc-lines = 0` printed the length of every doc comment, counted without its blank lines.
Python docstrings are strings, so requests has no doc comment.

| Corpus | Doc comments | Median | 90th percentile | 99th percentile | More than five lines |
| --- | --- | --- | --- | --- | --- |
| 13 Go modules | 2,701 | 2 | 5 | 17 | 217 (8%) |
| 20 npm packages | 768 | 2 | 5 | 14 | 76 (10%) |
| swift-argument-parser | 630 | 2 | 10 | 34 | 164 (26%) |
| zod | 477 | 1 | 3 | 12 | 20 (4%) |
| mattermost-plugin-github | 298 | 1 | 3 | 9 | 12 (4%) |
| rbenv | 34 | 3 | 8 | 14 | 10 (29%) |
| cobra | 329 | 1 | 4 | 8 | 11 (3%) |
| spring-petclinic-kotlin | 50 | 3 | 7 | 8 | 9 (18%) |
| okio | 889 | 2 | 10 | 25 | 143 (16%) |

The 90th percentile is between 3 and 10 lines, and 3 to 29 percent of the doc comments of a corpus have more than five
lines. A sample of 19 doc comments with more than five lines, 9 of the Go modules and 10 of the npm packages, holds 17
contracts with examples, lists, or notes, such as `NotSubsetf` of testify with four calls as examples. The other two are
one comment of lru-cache that repeats its first sentence, in two of its builds. No default limit fits these corpora, so
`short-doc-comment` applies only with `max-doc-lines` or `max-package-lines`, which a repository should set from its own
doc comments, as mattermost-plugins (4) and pi-mail (5) do.

## Equivalent PIT mutants

On 2026-11-27, the tests of the branches `kill-lang`, `kill-lang2`, `kill-ts`, `kill-kotlin`, `kill-go-core`, and
`tokens-api` killed most surviving mutants of `lang` and of the detectors, and the reviewers on these branches judged
the rest equivalent or reachable only by contrived input. The table below lists the mutants that still survive or have
no test in the measurement of ADR 011 at c6c94bc, with their lines at c6c94bc. For each mutant named in a review, the
PIT report of its branch gave five fields: the class, the method, the signature, the mutator, and the description. The
source of the named line at the commit of the review showed the code that the review describes. A lookup by these five
fields found the mutant in the reports of c6c94bc, and its line there holds the same code.

Kotlin compiles the body of an inline function of the standard library, such as `any`, `all`, `count`, or
`forEachIndexed`, into its caller, under line numbers after the end of the source file. The reviewers read some mutants
of such code and judged them equivalent, such as the shortcut for an empty `Collection` and the checks for an overflow
of an index or a count, which no input of this code reaches. In the reports of c6c94bc, 322 of the 814 mutants that
survive or have no test have a line after the end of their file, and 11 more are in the comparators of `sortedBy` and
similar functions, which Kotlin compiles into classes of their own. The table leaves these mutants out, except the
comparator of `Loops`, which a review named. The paths are relative to `cli/src/main/kotlin/de/seuhd/codeslop/cli/`.

| File | Lines (mutants) | Mutator of PIT | Why no test kills the mutant |
| --- | --- | --- | --- |
| `lang/Loops.kt` | 77, 151, 158, 172, 175, 197 | `CONDITIONALS_BOUNDARY` | No bracket is its own partner. |
| `lang/Chains.kt` | 110, 121 | `CONDITIONALS_BOUNDARY` | No bracket is its own partner. |
| `lang/Expressions.kt` | 71 | `CONDITIONALS_BOUNDARY` | No bracket is its own partner. |
| `lang/Loops.kt` | 166, 170, 184 | `CONDITIONALS_BOUNDARY` | The bound is at the end of the tokens. |
| `lang/Loops.kt`, `lang/Chains.kt` | 137, 263; 276 | `CONDITIONALS_BOUNDARY` | `isWord` of a negative index is false, so the guard `> 0` adds nothing. |
| `lang/Loops.kt` | 17 | `CONDITIONALS_BOUNDARY` | `it in innermost.indices` always holds. |
| `lang/Loops.kt` | 12, the comparator of `sortedBy` | `PRIMITIVE_RETURNS` | `find()` returns the loops in order. |
| `lang/Loops.kt` | 102 | `MATH` | Only `;` before `for` on the same line reaches it. |
| `lang/Chains.kt` | 157 | `CONDITIONALS_BOUNDARY` | Only an unbalanced `[` in a file that starts with `.` reaches it. |
| `lang/Expressions.kt` | 69 | `CONDITIONALS_BOUNDARY` | A comparison as the last token leaves an empty right side. |
| `lang/Tokens.kt` | 81 (2) | `CONDITIONALS_BOUNDARY`, `EMPTY_RETURNS` | The partner of an opening parenthesis comes after it, so it is never at index 0, and `Collections.emptyList()` is empty as well. |
| `lang/Tokens.kt` | 210 (3) | `CONDITIONALS_BOUNDARY` | The positions hold backticks, never a newline. |
| `lang/Lexer.kt` | 87 | `CONDITIONALS_BOUNDARY` | `previousWord` runs after a character that is not blank, so `end` never reaches 0. |
| `lang/Lexer.kt` | 93, 416 | `CONDITIONALS_BOUNDARY` | `indexOf` never returns 0 there. |
| `lang/Lexer.kt` | 185 (3) | `MATH` | The search for the close starts later only inside the opener `--[==[`, which does not hold a `]`. |
| `lang/Lexer.kt` | 220 | `VOID_METHOD_CALLS` | The loop steps over the closing bracket anyway. |
| `lang/Lexer.kt` | 447 | `CONDITIONALS_BOUNDARY` | The next line checks offset 0 again. |
| `lang/Imports.kt` | 55 | `MATH` | Only a Kotlin script line such as `PI * 2` right after an import reaches it. |
| `lang/LanguageAdapter.kt` | 15, 22, 35 (2) | `EMPTY_RETURNS` | `Collections.emptyList()` and `""` replace values that are empty already, and Kotlin never calls the bridges of `DefaultImpls`. |
| the adapters of AppleScript, Lua, Python, and the shell | 8 (2) and 13; 11; 8; 7 | `EMPTY_RETURNS` | The same. |
| `tests/detectors/common/AssertedTexts.kt` | 79 | `MATH` | The extra token is in the operand already, or does not hold words. |
| `tests/detectors/kotlin/Jvm.kt` | 43 | `CONDITIONALS_BOUNDARY` | The last token of a lambda is never a call name. |
| `tests/detectors/kotlin/Jvm.kt` | 576 | `CONDITIONALS_BOUNDARY` | The bound is at the last token, which cannot start a constant. |
| `tests/detectors/kotlin/Jvm.kt` | 577 | `CONDITIONALS_BOUNDARY` | An owner is removed at its own brace. |
| `tests/detectors/kotlin/Jvm.kt` | 579 | `MATH` | `X::class <word>` does not add an owner that holds a constant. |
| `tests/detectors/kotlin/Kotlin.kt` | 107 (2) | `CONDITIONALS_BOUNDARY` | The bounds are at the first and the last token. |
| `tests/detectors/kotlin/Kotlin.kt` | 127, 128 | `MATH` | `@Disabled` and `@Ignore` of JUnit take only `value`. |
| `tests/detectors/typescript/Script.kt` | 213, 225 | `MATH` | The walk to the enclosing bracket ends at the same bracket from either start. |

The table leaves out the review entries that the lookup could not confirm at c6c94bc:

- the two mutants of `tests/detectors/go/GoTesting.kt:223` of `tokens-api`, whose line is gone;
- `tests/detectors/common/AssertedTexts.kt:55` of `tokens-api`, because the test of a range moved into the class
  `Ranges`, and no review read its mutants;
- the entries of `kill-ts` and `kill-kotlin` for the files that `tokens-api` moved onto the navigation of the tokens,
  which `tokens-api` reports as gone with the guards that held them;
- the entries without a line, such as "about 40" in Go and the core and "index boundaries where 0 and -1 give the same
  result" in the TypeScript detectors.

The `interpreters` of `lang/LanguageAdapter.kt:29` and of the adapters of Go, Kotlin, Swift, and TypeScript came after
the reviews and have the same mutant of `emptyList()`, which no review read.
