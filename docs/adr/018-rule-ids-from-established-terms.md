# Which names do the rules of the rule sets take?

## Decision Metadata

### Status

Accepted

### Date

2026-12-22

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

A rule ID names a rule in each finding, suppression comment, baseline row, and table `[rules]`, where a reader meets it
without the rule set. A rule can be broken in several ways, each with its own examples, detector, and value of
`detection`, and a detector and a review can find the same smell. Some checks enforce a convention of a few
repositories that no source names.

## Considered Options

* A code of letters and a number, such as the rule code `E501` of Ruff.
* A key of 2 to 5 words composed from the principle of the rule, such as `always-passing-test`.
* An established term as the rule ID of each rule, and a variation of the rule for each way of breaking it.

## Decision(s)

The third option, because a term that a source outside code-slop uses for the concept lets a reader find the source
and its explanation. A reader has to look a code up in the rule set, and a composed key names the rule only in
code-slop.

* A rule ID is a term that a source uses word for word for the concept of the rule, such as `flaky-test` (Luo et al.
  2014) or `injection` (OWASP Top 10:2025). `rules/references.toml` quotes the sentence of the source that holds the
  term. A metaphor and a phrase composed from the words of a source are no rule ID.
* The check of the rule sets, which `CatalogCheckoutTest` runs in `gradle test`, refuses:
  * a rule ID other than lowercase words joined by hyphens, and a rule ID of one word for a rule category whose title
    has more than one word;
  * a rule ID that names two rules or two rule categories, or a rule and a rule category, and a rule ID that is also
    the ID of a reference in `rules/references.toml`;
  * a number word other than `one` in a rule ID, because `one` also means a single thing.
* A variation is one way of breaking the principle of a rule, which a table `[[rule.variation]]` of the rule defines
  with its title, examples, detector, and value of `detection`. One smell is one variation: a variation keeps every
  detector of the smell, and the field `judgment` of a deterministic variation holds what only a review decides.
* A variation has a rule ID of its own only where a source names it, such as `fixed-wait` for `flaky-test`. The findings
  of any other variation report the rule ID of its rule. Several variations of one rule may share a rule ID, and a
  rule ID names the variations of one rule only.
* The field `detection` of a rule or a variation holds `deterministic`, `heuristic`, or `judgment`. A rule ID whose
  rule and variations are all `judgment` has no detector.
* A rule ID whose findings count against the baseline has no deterministic variation, so that
  `[tests] heuristics = "report"` cannot turn a deterministic finding into a report.
* An entry of a profile names a rule ID, and the variation by its title where several variations report that rule ID.
  Each deterministic variation of the test rule set needs, in each test profile, an entry with a detector, an entry in
  `[[not-applicable]]`, or a tool in `[[native]]` that covers it
  ([ADR 022](022-tools-that-the-profiles-name.md)). The detectors of a rule ID must find the bad example of each of
  its entries and nothing in the good one.
* A convention of the repositories that no source names gets no rule ID. Its check is a feature that a repository
  turns on with a setting, and a finding names that setting, such as `[comments] max-doc-lines`. A suppression comment
  names a check of the comment convention by its name in `[comments] rules`, such as `short-comment-lines`.

## Consequences

* A finding reports the rule ID of its variation or of its rule, with the message of the variation, and the kind of a
  row of `scan-tests` is that rule ID. A suppression comment covers the findings of every variation that reports the
  rule ID that it names ([ADR 005](005-suppressions-and-baseline.md)).
* A rule ID is longer than a code, so a suppression comment and a line of prose that names a rule get longer.
* A new rule needs a source that names its concept. Without one, the check is a variation of a rule that has a
  source, or a convention with a setting.
* `[rules.<rule ID>]` switches a rule with all its variations ([ADR 021](021-one-table-that-switches-the-rules.md)).
