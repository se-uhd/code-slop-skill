# Measurements of the test scanner

`code-slop scan-tests --candidates` ran read-only over the main checkouts of the five repositories that use code-slop,
on 2026-11-27, with the defaults and without a configuration file. The table counts the errors per rule and repository,
after the tuning that the next section describes. A false positive is a hit where the pattern of the rule is absent. A
justified hit has the pattern on purpose, and the repository allows it with an escape hatch, a configuration, or the
baseline.

| Repository | Commit | Test files | Time |
| --- | --- | --- | --- |
| coffee-kitty | d0b5661 | Kotlin | 0.7 s |
| campus-coffee-consumption | 80944ccf | Kotlin, TypeScript | 3.7 s |
| mattermost-plugins | 1d96774 | Go, TypeScript | 1.1 s |
| pi-mail | dd986d0 | TypeScript, shell | 0.8 s |
| seuhd-infra | v7.1.1 (35007b5) | bats | 0.3 s |

## Errors

| Rule | coffee-kitty | campus | mattermost | pi-mail | seuhd-infra | False positives | Justified |
| --- | --- | --- | --- | --- | --- | --- | --- |
| T2b | 30 | 37 | | | | 0 | 26 in `models/`, whose model abstracts the numbers by design |
| T1b | | | 9 | | | 0 | 0; the 3 in thesis are findings of the review |
| T3c | | | 1 | | | 0 | 0 |
| T11 | | | | | 1 | 0 | 0 |
| I1c | | | 2 | | | 0 | 0 |
| I2 | 1 | 54 | | | | 0 | 1 in `models/`, and 38 call orders in campus that ADR 020 of campus requires |
| I3 | 3 | 4 | | | | 0 | all 7 in `models/`, which checks the code by reflection by design |
| I4b | 4 | | | | | 0 | 0; 4 lines in 2 tests |
| I5 | | 1 | 7 | 12 | 1 | 0 | 7: delays of a fake server or a route on purpose (campus 1, mattermost 3, pi-mail 2), and a lock released from a background job (seuhd-infra 1) |
| I6 | 5 | 6 | | | | 0 | all 11 in `models/`, whose rule checks read the source on purpose |
| N9 | | 1 | | 3 | | 0 | 0 |
| I1 (baseline) | 4 | 171 | 142 | 270 | 23 | not classified | see below |

I1 is heuristic and runs against a baseline: a repository records the current count per file once, and a new
occurrence fails. The four hits in coffee-kitty are the incidental messages of finding I-1 of its review. The reviews
counted 94 such assertions in mattermost-plugins with at least two words, and 201 test lines in pi-mail with at least
five words, against 142 and 270 here with at least three words on both sides.

The other deterministic rules (N1 to N6, N8, F6, T3) gave no hit in the five repositories after the tuning.

## Candidates

Candidates need judgment, so the scan prints them only with `--candidates`, for the review skills.

| Rule | coffee-kitty | campus | mattermost | pi-mail | seuhd-infra |
| --- | --- | --- | --- | --- | --- |
| I1b | 14 | 286 | 278 | 726 | 83 |
| F2 | | 17 | 158 | 9 | 11 |
| N11 | 12 | 47 | | | |
| N8 | 1 | 14 | | | |
| I2 (TypeScript) | | 66 | | | |
| T9 | | | 6 | | |
| I12 | | | | 9 | 2 |

## Tuning

The first run found these false positives, and the rules changed so that none remains:

- N1, 10 in campus: a test name in backticks with an apostrophe, such as `user's`, opened a character literal, so the
  detector took the next function for the test. The Kotlin adapter now reads a name in backticks as an identifier.
- I5, 13 in campus and pi-mail: `setTimeout` without a delay or with a delay of 0 yields one turn of the event loop and
  waits for nothing, and a sleep in a loop polls. I5 now skips both, in every language.
- N9, 1 in campus: `.not.toThrow()` asserts that nothing throws, so its missing argument is correct.
- T1b, 5 in mattermost-plugins: an exported field of a configuration that the test passes in, and a variable that the
  test file declares itself. T1b now flags unexported fields, package variables of the production code, and the
  timeout of an HTTP client.
- T3c, 6 in mattermost-plugins: probes under the build tag `probe` log by design. T3c and I5 skip the build tags `e2e`,
  `integration`, `probe`, and `smoke`, which `[tests.rules.<ID>] go-build-tags` changes.
- T11, 1 in seuhd-infra: `&&` inside `[[ ]]` is an operator of the condition, not a command list.
- T2b, 1 in coffee-kitty: `Int.MAX_VALUE` of the standard library. T2b now needs the class or object that declares the
  constant in the production code, or an import of the constant.
- I4b counted the imports of a test as well, so a pattern detector now skips import statements, and I6 flagged a test
  that writes a file under `src/main/`, so I6 now needs a read of the path.

## Configuration of the consumers

The justified hits in `models/` of coffee-kitty and campus follow from a decision of each repository, so the
repository configures them once:

```toml
[tests.rules.T2b]
exclude = ["models/**"]

[tests.rules.I3]
exclude = ["models/**"]

[tests.rules.I6]
exclude = ["models/**"]
```

The call orders of campus that ADR 020 requires take `code-slop: allow-file I2 ADR-020 requires the lock order` in
each of the test files.
