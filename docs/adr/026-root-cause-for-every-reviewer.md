# Which reviewers check the root cause of a defect?

## Decision Metadata

### Status

Accepted

### Date

2026-12-22

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

[ADR 019](019-four-reviewers-by-evidence.md) gives the rule categories of `rules/review.toml` to four reviewers by the
evidence that each produces, and the kind of a changed file decides which reviewers a review starts. The rule category
`root-cause` holds the rules `workaround` and `incomplete-fix`. A workaround or an incomplete fix leaves a defect of
another rule category in the code, such as a wrong result, a vulnerability, or a test that no longer catches a change of
the production code. A run in a scratch copy, a reproduction with a harmless marker, or a change of the production code
shows such a defect. The exact lines and their cost to a reader, which the reviewer of maintainability, architecture,
and documentation gives as evidence, do not show it.

A change of only tests needs the reviewers of functional correctness and robustness and of the tests. A change of only
configuration needs the reviewers of functional correctness and robustness and of security. Neither change starts the
reviewer of maintainability, architecture, and documentation, although a retry around a flaky test or a lowered
threshold in a properties file is a typical workaround.

## Considered Options

* One reviewer holds `root-cause`: the reviewer of maintainability, architecture, and documentation, which reads the
  lines.
* Every reviewer holds `root-cause` for the defects in its own rule categories, with its own evidence.

## Decision(s)

The second option. The reviewer that finds a defect can also show that a workaround hides it or that a fix leaves it at
another place, with the evidence that it already produces. With the first option, no reviewer holds `root-cause` in a
change of only tests or only configuration, and the reviewer of the tests checks only the variation "A change that
weakens a check" of `workaround` there.

| Reviewer | Evidence of a workaround or an incomplete fix |
| --- | --- |
| Functional correctness and robustness | a run in a scratch copy that reproduces the defect past the workaround, such as with an input that a special case does not cover, or at another place with the same cause |
| Security | a reproduction with a harmless marker, past the workaround or at the other place |
| The tests | a change of the production code that a weakened test no longer catches, or that a test with the defect of a fixed test does not catch |
| Maintainability, architecture, and documentation | the exact lines of the workaround or of each other place, the place where the cause starts, and the cost to a reader |

The reviewer of maintainability, architecture, and documentation keeps the workarounds and the incomplete fixes in its
own rule categories, such as a detour around a constraint, or a corrected sentence with a wrong copy in another
document.

## Consequences

* `RuleCategories` adds `root-cause` to the rule categories of every changed file. The line `categories:` of
  `show-review-plan` therefore lists it for a change of only tests or only configuration too, and the single reviewer of
  a short review of such a change holds it.
* The evidence of `root-cause` in `rules/review.toml` is the evidence of the rule category of the defect. The brief of a
  reviewer in `review-repo` lists the evidence of each reviewer for a workaround and an incomplete fix.
* Two reviewers can report the same workaround when it hides defects in the rule categories of both. The merge step of
  `review-repo` combines the findings with the same cause at the same place into one finding.
* The replay of ADR 019 ran with `root-cause` at one reviewer. The number of findings of `root-cause` that the other
  reviewers add, and their cost in tokens, are not measured.
