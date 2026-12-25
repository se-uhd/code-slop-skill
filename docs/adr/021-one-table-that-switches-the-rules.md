# How does a repository turn a rule on or off?

## Decision Metadata

### Status

Accepted

### Date

2026-12-22

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

`scan-tests`, `check-markdown`, and the review skills apply the rules of the rule sets of code-slop. A repository needs
to turn off a rule that does not fit it, with a reason that a reviewer can read, and to turn on a convention that it
follows. A convention is a rule that requires one of several equally valid styles, such as the format of a changelog.
Each rule has variations, the ways of breaking its principle, and a variation has a rule ID of its own when a source
names it, such as `fixed-wait` of `flaky-test`.

## Considered Options

* A switch in the table of each check that applies the rule.
* The field `default` of each rule ID in the rule sets, and one table `[rules]` in the configuration file with a switch
  for each rule ID, also for the rule ID of a variation.
* The field `default` of each rule in its rule set, and one table `[rules]` with one switch per rule, which turns the
  rule on or off together with all its variations.

## Decision(s)

The third option. A reader of the configuration finds every switch in one place, the rule sets state the default of
each rule, and the reason for a rule that a repository turns off stays next to its switch. A variation cannot stay on
while its rule is off, or the reverse.

* The field `default` of a `[[rule]]` holds `on` for a rule that applies in each repository unless `[rules]` turns it
  off, and `off` for a convention that a repository turns on. A rule without the field is on. A variation takes the
  value of its rule. The check of the rule sets, which `CatalogCheckoutTest` runs in `gradle test`, refuses any other
  value, and the field in a variation.
* `[rules]` holds `<rule ID> = true` or `false`, or a table `[rules.<rule ID>]` with `enabled`, `reason`, and the
  options of the rule, which apply to each of its variations. The options are keys of that table, such as `exclude`,
  `min-words`, and `prefixes` for `scan-tests`, `last-unchecked-release` of `keep-a-changelog`, and `template`,
  `min-options`, and `max-options` of `architecture-decision-record`.
* Turning off a rule that is enabled by default needs a reason, which must hold a letter. `scan-tests` fails on such a
  rule without a reason, on a key of `[rules]` that names no rule ID, and on the rule ID of a variation, with a message
  that names its rule.
* Every rule of the rule sets has `default = "on"`. The maintainer enables `keep-a-changelog` by default, although Keep
  a Changelog is one of several formats of a changelog, and a repository with another format turns it off with its
  reason. The value `off` stays for a convention that a repository turns on.

## Consequences

* While `keep-a-changelog` is on, `check-markdown` reports a missing `CHANGELOG.md` when it checks the whole
  repository and the repository has a configuration file. The review skills leave out each rule that `[rules]` turns
  off, and each rule with `default = "off"` that it does not turn on.
* A change that turns off a rule also turns off all its variations. `check-baseline` and the commands for the hooks
  report such a change as a finding of `workaround` with the kind `loosened-configuration`.
* The comparison of a change with its base reports the findings of the variation "A change that weakens a check" of
  `workaround` also while `[rules]` turns `workaround` off, because it also reports the change that turns a rule off.
* A repository cannot turn off a single variation. It narrows the rule with `exclude`, or it names the rule in a
  suppression comment, or the variation where the variation has a rule ID of its own, each with its reason.
