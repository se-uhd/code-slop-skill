# How many reviewers does an adversarial review start?

## Decision Metadata

### Status

Accepted

### Date

2026-12-27

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

`review-repo` and `review-diff` start reviewers, subagents that each look for defects in the rule categories of their
brief, and then critics, which try to disprove each finding. One reviewer per rule category of `rules/review.toml` gives
seven reviewers in a full review of code. In 26 such full reviews that code-slop recorded for its own changes before
2026-12-18, 86% of the 693 confirmed findings came from a single reviewer, and the reviewer of each rule category
reported critical findings that no other reviewer reported. Each of the seven reviewers used a median of 321,342 tokens.
The findings of missing tests came from the reviewer of functional correctness, whose brief added the mutants of the
changed lines to its own search.

## Considered Options

For the number of reviewers:

* Seven reviewers, one per rule category.
* Four reviewers, one for each kind of evidence that a finding needs.
* Five reviewers: the four, with robustness as a reviewer of its own.
* One reviewer with all rule categories, as in a short review.

For the changes that start the reviewer of maintainability, architecture, and documentation, besides documents, test
data, and code:

* No other change.
* A change of an instruction for an agent or of a configuration.
* A change of an instruction, a configuration, or a test.

## Decision(s)

Four reviewers, each with the rule categories whose evidence it produces, and with explicit robustness steps in the
brief of the reviewer of functional correctness and robustness:

| Reviewer | Rule categories | Evidence |
| --- | --- | --- |
| Functional correctness and robustness | `functional-correctness`, `robustness` | a run of the code in a scratch copy |
| Security | `security` | a reproduction in a scratch copy with a harmless marker |
| The tests | the whole test rule set, and the test conventions of the repository | a change of the production code that no test catches, or a refactoring that breaks a test |
| Maintainability, architecture, and documentation | `maintainability`, `architecture`, `documentation` | the exact lines and their cost to a reader |

Every reviewer also holds `root-cause` for the defects of its own rule categories
([ADR 026](026-root-cause-for-every-reviewer.md)).

On 2026-12-18, a replay ran the four reviewers on the ranges of six full reviews that code-slop had recorded, with
1,499 changed lines in all. The four reviewers found 48 of the 69 defects that the critics of those reviews had
confirmed (70%), and 12 of the 16 critical and major ones (75%), at 72% of the tokens of the seven reviewers. The
reviewer of the tests found every missing test that the recorded review found in four of the five ranges that had one.
In the replay, the reviewer of maintainability, architecture, and documentation held `root-cause` alone.

Robustness had the most misses, with 7 of the 21 missed defects, such as the running time on large input, races, and
environment values. Explicit steps in the brief, which ask for a run with large and unusual input, concurrent runs with
an interruption, and other environment values, cost no further reviewer. A fifth reviewer would cost about 90% of the
tokens of the seven reviewers. One reviewer with all rule categories reported 13 of 25 confirmed findings in five
earlier ranges of 43 to 105 lines, too few for a full review.

The kind of a changed file decides the reviewers:

| Changed file | Reviewers |
| --- | --- |
| A document | maintainability, architecture, and documentation |
| A test | the tests; functional correctness and robustness |
| Test data | the tests; functional correctness and robustness; maintainability, architecture, and documentation |
| An instruction for an agent, or a configuration | security; functional correctness and robustness; maintainability, architecture, and documentation |
| Any other file | all four |

On 2026-12-27, a count of the 698 findings of 29 full reviews from 2026-12-09 to 2026-12-17 showed which findings came
only from the rule categories of the reviewer of maintainability, architecture, and documentation. In instructions for
agents, these were 22 of 36 findings, 10 of them major, and in configurations 6 of 16, one of them critical, so both
kinds of files start this reviewer. In tests, they were 11 of 22 findings, all minor. A change of only tests does not
start this reviewer, so its review misses such findings.

A folder such as `tests` marks test data only outside a production source set, such as `src/main`. The reviewer of
maintainability, architecture, and documentation reads the documents and the test data for indirect prompt injection.

The test rule set has no rule categories, because one reviewer applies all of it, and rule categories would only repeat
its rules. Each rule of `rules/tests.toml` has the field `evidence` instead. The rule categories of `rules/review.toml`
take their names from the terms of standards, such as ISO/IEC 25010:2023 for `functional-correctness`. The rule
category of `workaround` and `incomplete-fix` is `root-cause`, the term of ISO/IEC/IEEE 24765:2017 in SEVOCAB,
https://pascal.computer.org/sev_display/index.action, read on 2026-12-19: "root cause: source of a defect such that if
it is removed, the defect is decreased or removed".

## Consequences

* A full review of code starts each reviewer that the changed files need, and a short review starts one reviewer with
  all their rule categories. Both start one critic per batch of at most 20 findings. Over 134 critics of the reviews
  that code-slop recorded from 2026-12-09 to 2026-12-17, a critic used about 163,000 tokens plus 9,800 per finding, and
  batches of 10 to 20 findings refuted no fewer findings than batches of 1 to 3.
* The new findings of a follow-up get no critic. From 2026-12-19 to 2026-12-27, 26 of 39 recorded follow-ups reported 79
  new findings, for which critics would use about 5.0 million tokens. When critics refute 11.5% of them, as in the
  recorded full reviews, they use about 550,000 tokens per refuted finding, against a median of 213,434 tokens for one
  more follow-up.
* The reviewer of the tests runs only the test classes or the test files that cover the changed code, never the whole
  test suite for each change, since it was the slowest reviewer in five of the six replays.
* `show-review-plan` prints the rule categories that the changed files need in the line `categories:`, with `tests` for
  the test rule set, and `write-review-record` refuses a report that lacks one of them
  ([ADR 027](027-a-record-of-the-pushed-tip.md)). The check of the rule sets, which `CatalogCheckoutTest` runs in
  `gradle test`, fails on a rule without a rule category of its rule set, on a rule category without a rule, and on the
  field `category` in a rule set without rule categories.
* The replay ran once per range, so the spread between runs of one reviewer is unknown, and the robustness steps are
  not measured.
