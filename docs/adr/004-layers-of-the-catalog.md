# How does the repository keep the general rules apart from their implementations?

## Decision Metadata

### Status

Accepted

### Date

2026-11-27

### Involved

* Sebastian Baltes (decision)
* Claude Code (analysis and implementation)

## Context

The test catalog has to grow with new languages, frameworks, mutation tools, and patterns. Reviews of five
repositories found the same test smells in Kotlin, Go, TypeScript, Swift, and shell, each in the idiom of its
framework. A rule written for one framework does not carry over to the next framework, and a scanner that hard-codes its
languages has to change for each new language.

## Considered Options

* One catalog per language, each with its own rules.
* General rules, profiles per framework, and implementations that a registry finds.

## Decision(s)

The second option (`docs/design.md`, Layers).

* `plugins/code-slop/rules/` holds the general catalogs as TOML. A general rule does not contain the name of a language,
  a framework, or a tool.
* `plugins/code-slop/profiles/<language>/<framework>/profile.toml` shows each rule in one framework with a bad and a
  good example. It lists the rules that do not apply, each with a reason, and the native tool that checks a rule. Its
  `[diff]` table names the assertion and skip syntax and the build files that `change-weakens-test` compares in a
  change.
* Language adapters, detectors, and mutation adapters are `java.util.ServiceLoader` services, so a new one takes a
  class and a line in its service file.
* The data files are in the plugin directory, because a client installs only that directory, and a skill reads them by
  paths relative to its own directory. The jar holds the plugin directory under `code-slop/`.
* `code-slop catalog --check` runs in `gradle check` and keeps the layers apart. It checks that every reference names an
  existing rule, that no general rule contains the name of a language or a tool, and that `docs/catalog/` is current. In
  each profile, every deterministic rule needs a detector, a reason, or, for a rule that `diff` checks, such as
  `change-weakens-test`, the syntax in `[diff]`. A test runs every bad and good example through the scanner, including
  its selection of the profiles.

## Consequences

* A detector needs an entry with examples in its profile, so the examples both document and test the detector.
* A rule that a detector decides in one framework but that needs judgment in another is deterministic in the catalog,
  and the other profile declares it not applicable, with the reason. In a profile without markers, an entry holds for
  the whole language.
