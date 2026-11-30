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

The test catalog has to grow by languages, frameworks, mutation tools, and patterns. The reviews of five repositories
found the same smells in Kotlin, Go, TypeScript, Swift, and shell, each in the form of its framework. A rule that
names a framework cannot be applied to the next one, and a scanner that hard-codes its languages changes with each new
one.

## Considered Options

* One catalog per language, each with its own rules.
* General rules, profiles per framework, and implementations that a registry finds.

## Decision(s)

The second option (`docs/design.md`, Layers).

* `plugins/code-slop/rules/` holds the general catalogs as TOML. A general rule names no language, framework, or tool.
* `plugins/code-slop/profiles/<language>/<framework>/profile.toml` shows each rule in a framework with a bad and a good
  example, the rules that do not apply with the reason, and the native tool that checks a rule. Its `[diff]` names the
  syntax of the assertions, the skips, and the build files that `change-weakens-test` compares in a change.
* Language adapters, detectors, and mutation adapters are services of `java.util.ServiceLoader`, so that a new one adds
  a class and a line in its service file.
* The data files are inside the plugin directory, because a client installs only that directory and a skill reads them
  relative to its own directory. The jar holds the plugin directory under `code-slop/`.
* `code-slop catalog --check` in `gradle check` keeps the layers apart: every reference names an existing rule, every
  deterministic rule has a detector, a reason, or for `change-weakens-test` the syntax of `[diff]` in each profile, no
  general rule names a language or a tool, and `docs/catalog/` is current. A test runs every bad and good example
  through the scanner and its selection of the profiles.

## Consequences

* A detector needs an entry with examples in its profile, so the examples document and test it at once.
* A rule that is deterministic in one framework and judgment in another is deterministic in the catalog and declared
  not applicable, with the reason, in the other profile. An entry of a profile without markers holds for its language.
