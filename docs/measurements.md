# Measurements of the test scanner

`code-slop scan-tests --candidates` ran read-only over clones of the main checkouts of the five repositories that use
code-slop, on 2026-11-27, with the defaults and without a configuration file. The clone of mattermost-plugins leaves out
`coffeekitty/server/knowledge/` and `coffeekitty/spec/`, and the clone of pi-mail leaves out `local/`. The table counts
the errors per rule and repository after the tuning that the next sections describe. A false positive is a finding where
the pattern of the rule is absent. A justified finding has the pattern on purpose, and the repository allows it with an
exemption, a configuration, or the baseline. The time is the median of three runs of the jar on one machine (16
cores, Apple M4 Max), with other builds running.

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
| T2b | 14 | 37 | | | | 0 | 26 in `models/`, where the model abstracts the numbers by design |
| T1b | | | 6 | | | 0 | 0; the timeouts of the unit under test, which the rule defines as findings |
| I3 | 6 | 7 | | | | 0 | all 13 in `models/`, which checks the code by reflection by design |
| I4b | 4 | | | | | 0 | 0; 4 lines in 2 tests |
| I5 | | 1 | 6 | 8 | 1 | 0 | delays of a fake server or a route on purpose, and a lock released from a background job |
| I6 | 5 | 8 | | | | 0 | all 13 in `models/`, where the rule checks read the models and the source on purpose |
| N9 | | 1 | | 3 | | 0 | 0 |
| F6 | | 1 | | | | 0 | 0; `retries: process.env.CI ? 1 : 0` of `frontend/playwright.config.ts` |
| T11 | | | | | 1 | 0 | 0; a check before `&&` in the middle of a test. The 46 `[[ ]]` in the middle of a test count only with `[tests.bats] bash` before 4.1, and seuhd-infra runs Bash 5 on Ubuntu 26.04 |
| I2 (baseline) | 1 | 54 | | | | not classified | the call orders in campus that ADR 020 of campus requires |
| I1 (baseline) | 6 | 196 | 406 | 470 | 23 | not classified | see below |

I1 and I2 are heuristic and run against a baseline: A repository records the current count per file once, and a new
occurrence fails. I2 in campus has 43 findings in Kotlin and 11 in TypeScript. A check that a call did not happen, such
as `never()`, `times(0)`, or `verifyNoInteractions`, and a count of one, which the plain `verify` already expresses, are
not I2 findings. The four I1 findings of the first measurement in coffee-kitty are the incidental messages of finding
I-1 of its review, and the two new ones are expected messages of a check that an assertion lists over several lines. The
reviews counted 94 such assertions in mattermost-plugins with at least two words, and 201 test lines in pi-mail with at
least five words, against 406 and 470 here with at least three words on both sides. In mattermost-plugins, most findings
are `if !strings.Contains(got, "...")`, which the first version took for a check of absence. In pi-mail, 7 of the
findings come from the lexer of `fix-checkers`, which splits a template string of the production code at its
interpolations.

The other deterministic rules (N1 to N6, N8, T3, T3c, and I1c) gave no finding in the five repositories.

## Candidates

Candidates need judgment, so the scan prints them only with `--candidates`, for the review skills.

| Rule | coffee-kitty | campus | mattermost | pi-mail | seuhd-infra |
| --- | --- | --- | --- | --- | --- |
| I1b | 8 | 30 | 91 | 198 | 60 |
| F2 | | 17 | 178 | 9 | 11 |
| N11 | 14 | 47 | | | |
| N8 | 1 | 14 | | | |
| T9 | | | 4 | | |
| I12 | | | | 9 | 2 |

## Tuning

The first run found these false positives, and the rules changed so that none remains:

- N1, 10 in campus: A test name in backticks with an apostrophe, such as `user's`, opened a character literal, so the
  detector took the next function for the test. The Kotlin adapter now reads a name in backticks as an identifier.
- I5, 13 in campus and pi-mail: `setTimeout` without a delay or with a delay of 0 yields one turn of the event loop and
  waits for nothing, and a sleep in a loop polls. I5 now skips both, in every language.
- N9, 1 in campus: `.not.toThrow()` asserts that nothing throws, so its missing argument is correct.
- T1b, 5 in mattermost-plugins: an exported field of a configuration that the test passes in, and a variable that the
  test file declares itself. T1b now flags unexported fields, package variables of the production code, and the
  timeout of an HTTP client.
- T3c, 6 in mattermost-plugins: Probes under the build tag `probe` log by design. T3c and I5 skip the build tags `e2e`,
  `integration`, `probe`, and `smoke`, which `[tests.rules.<ID>] go-build-tags` changes.
- T11, 1 in seuhd-infra: `&&` inside `[[ ]]` is an operator of the condition, not a command list.
- T2b, 1 in coffee-kitty: `Int.MAX_VALUE` of the standard library. T2b now needs the class or object that declares the
  constant in the production code, or an import of the constant.
- I4b counted the imports of a test as well, so a pattern detector now skips import statements, and I6 flagged a test
  that writes a file under `src/main/`, so I6 now needs a read of the path.

## Tuning after the adversarial review

An adversarial review found 81 syntactic variants that passed 20 of the 21 deterministic rules, such as an import
alias of `@Test`, `it.only.each`, `void expect(...)`, a sleep in the loop over the cases of a table-driven test, and a
matcher on the next line. The detectors now match the tokens of the lexer, the aliases of the imports, the chains of
calls, and the loops, which a scan finds once per file. `VariantsTest` checks each variant. A new measurement on
2026-11-27, after the merge of `fix-checkers` and `fix-hooks`, found that the scanner catches 79 of the 81. The lexer
reads a here-string of bash, and a full scan reads a test file with a name that Git quotes (M2), such as
`ÜberweisungTest.kt`, `With SpaceTest.kt`, and names with a quote or a backslash. The scanner misses the exported field
and the composite literal of T1b (G07, 2), which set the configuration that a caller passes in. The first tuning
excluded them after 5 false positives in mattermost-plugins.

The same review changed the measurement in these ways:

- The scanner skips only the generated directories that a language adapter declares relative to the root, so the tests
  of a package named `build` or `vendor` count. Outside a Git working tree, the scanner walks the files on disk.
- N4 accepted only a check in parentheses. `assertThat(x).isNotNull` and `.singleElement()` are checks, and 14 false
  positives of the first version of the token detectors in campus are gone.
- I5 skips a polling loop without braces, such as `for (let i = 0; i < 150 && !done(); i++) await sleep(10)`, which gave
  4 false positives in pi-mail and 1 in mattermost-plugins, where the sleep is the post statement of the loop.
- I1 reads the values of assertions and the operands of `==` and `!=`, also over line breaks, and no longer the name of
  a test or the message of an assertion. A fixture or a helper under `test`, `e2e`, or `testdata` is not production
  code.
- I2 is heuristic, and checks that a call did not happen are not findings, as the student review of coffee-kitty asked.
- N4 of Mockito took `totpService.verify(...)` in a stub for a verification without its call, 8 false positives in
  campus. It now reads the chain of calls and needs a `verify` of Mockito.
- The scan of campus takes half the time, because a scan finds the loops of a file once.

## Configuration of the consumers

The justified findings in `models/` of coffee-kitty and campus follow from a decision of each repository, so the
repository configures them once:

```toml
[tests.rules.T2b]
exclude = ["models/**"]
reason = "The model abstracts the numbers of the domain by design."

[tests.rules.I3]
exclude = ["models/**"]
reason = "The conformance tests read the model classes by reflection by design."

[tests.rules.I6]
exclude = ["models/**"]
reason = "The rule checks of the models read the models and the source on purpose."
```

A rule that the configuration turns off or narrows needs such a `reason`, and a full scan prints it.

The call orders of campus that ADR 020 requires take `code-slop: allow-file I2 ADR-020 requires the lock order` in
each of the test files.
