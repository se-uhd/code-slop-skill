# Which static analysis and which thresholds does the build use?

## Decision Metadata

### Status

Accepted

### Date

2026-11-27

### Involved

* Sebastian Baltes (decision)
* Claude Code (analysis and implementation)

## Context

The repositories that use code-slop fail their builds on a warning of the Kotlin compiler, on a finding of ktlint or
detekt, and on a drop of coverage or of the mutation score (ADR 010 of Coffee Kitty, ADRs 075 and 082 of
campus-coffee-consumption). The tool that checks their tests must meet the same rules.

## Considered Options

* Take over the rules and thresholds of Coffee Kitty.
* Take over the rules, and measure each threshold on this repository.

## Decision(s)

The second option, because a threshold without a measurement on this code cannot be checked.

* The Kotlin compiler fails on a warning in every compilation and in every Gradle script.
* ktlint checks every Kotlin file and Gradle script in the official style with lines of at most 120 characters. ktlint
  and the default of detekt leave out the lines inside a string, so `MaxLineLength` of detekt sets
  `excludeRawStrings: false`, and the limit holds for strings as well.
* detekt applies its default rules and `config/detekt/detekt.yml` to `src/main` and `src/test` of each subproject and,
  in `detektBuildLogic`, to `build-logic` and the Gradle scripts. `detektMain` and `detektTest` apply the rules of
  `config/detekt/type-resolution.yml` with type resolution. No baseline of detekt accepts an existing finding.
* ktlint and detekt run on their own Kotlin compilers, `ktlint-kotlin` and `detekt-kotlin` of the version catalog.
* Qodana leaves out its inspection `DestructuringDeclaration`, because it asks for more than the 3 entries that
  `DestructuringDeclarationWithTooManyEntries` of detekt allows.

## Consequences

* Code that the default rules of detekt reject, such as a class with more than 11 functions, is split.
* The coverage minimums, the mutation thresholds, and the limit of the duplicate check follow from measurements that
  ADR 007 and ADR 011 record.
