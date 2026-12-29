# How does code-slop keep its rules apart from the languages?

## Decision Metadata

### Status

Accepted

### Date

2026-12-22

### Involved

* Sebastian Baltes (decision)
* Claude Opus 5.5 (implementation)

## Context

The test rule set and its profiles grow with new languages, frameworks, mutation tools, and test smells. In November
2026, reviews of five repositories found the same test smells in Kotlin, Go, TypeScript, Swift, and shell, each in the
idiom of its framework. A rule written for one framework does not carry over to the next one, and a command that
hard-codes its languages has to change for each new language. The review skills and `scan-tests` apply the same rules,
so that a review and a detector report the same rule ID for the same test smell.

## Considered Options

* One rule set per language, each with its own rules, examples, and detectors.
* Rule sets whose rules name no language, a profile per framework that shows how each rule appears there, and detectors
  and mutation adapters that `java.util.ServiceLoader` finds.

## Decision(s)

The second option. A rule states its principle once, so a new framework adds a profile and leaves the rules as they
are, and a new detector or mutation adapter adds a class and leaves the core as it is. A rule set per language would
hold each rule once per language, and a change of a rule would have to change each copy.

* `plugins/code-slop/rules/<rule set>.toml` holds the rule sets `tests`, `review`, and `markdown`. No text of a rule or
  a rule category, such as its principle or its rationale, names a language, a framework, a tool, or a repository that
  code-slop was measured on. The references of a rule may name them.
* `plugins/code-slop/profiles/<language>/<framework>/profile.toml` shows each rule in one framework with a bad and a
  good example. It lists the rules and variations that do not apply, each with a reason, and the tools that already
  decide a variation ([ADR 022](022-tools-that-the-profiles-name.md)). Its `[diff]` table names the syntax of assertions
  and skips and the build files and the keys of the tools whose thresholds the variation "A change that weakens a check"
  of `workaround` compares in a change ([ADR 034](034-losses-over-all-changed-tests.md)). A profile without `markers`
  applies to every test file of its language, so its entries hold for the whole language.
* Detectors and mutation adapters are `java.util.ServiceLoader` services, so a new one is a class and a line in its
  service file, and `RegistryTest` fails when the line is missing. The detectors of a language import no detector of
  another language, and the command line runs a mutation adapter only through its interface. How code-slop reads the
  files of a language is in [ADR 029](029-files-of-a-language.md).
* The rule sets, the profiles, and the skills are in `plugins/code-slop/`, because an agentic coding tool installs only
  the plugin directory and a skill reads the rule sets by paths relative to its own directory. The jar holds this
  directory under `code-slop/`, so `scan-tests` reads the same rule sets and profiles as the skills, also without a
  checkout of code-slop.
* `CatalogCheckoutTest` runs the check of the rule sets and the profiles on this checkout in `gradle test`. Each
  detector, profile entry, adapter, and reference must name something that exists, and each test profile must detect
  each deterministic variation, leave it to a tool, or declare it not applicable. For the variation "A change that
  weakens a check" of `workaround`, a test profile names its assertions and skips in `[diff]` instead of a detector, and
  the `SkipDetector` of `neverfail-test` decides whether a skip gives its reason.
  `docs/catalog/rules.md` must hold what `gradle :cli:writeCatalogDocuments` writes: one summary table per rule set with
  the rule ID, the title, the detection, and the detectors of each rule and variation. `ProfileExamplesTest` runs every
  bad and good example through `scan-tests`, so that `scan-tests` selects the profiles as it does in a repository.

## Consequences

* A detector needs an entry with both examples in its profile, so the examples document and test the detector.
* A rule that a detector decides in one framework but that needs judgment in another stays deterministic in the
  rule set, and the other profile declares it not applicable, with the reason.
* `ExtensionTest` adds a language, a profile, a detector, and a mutation adapter that exist only in the test, and they
  pass the example test and the check of the rule sets and the profiles without a change of other code.
* The text of a rule cannot show how a framework writes its test smell. A reader finds that in the examples of the
  profile of the framework.
* After a change of a rule or a profile, `CatalogCheckoutTest` fails until `gradle :cli:writeCatalogDocuments` writes
  `docs/catalog/rules.md` again.
